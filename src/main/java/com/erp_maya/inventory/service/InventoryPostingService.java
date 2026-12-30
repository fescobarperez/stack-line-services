package com.erp_maya.inventory.service;

import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.inventory.domain.StockMovement;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Lleva a contabilidad lo que se mueve en bodega.
 *
 * El monto sale siempre de los movimientos del kárdex, cada uno con el costo que
 * tenía: así el inventario del libro y el de la bodega se mueven igual, y lo que
 * regresa entra al mismo costo con que salió.
 *
 * Un movimiento sin costo —un producto que no lo tiene, o uno anterior a la
 * migración 125— no genera partida: no hay nada que valuar.
 */
@Singleton
public class InventoryPostingService {

    /** Origen de la partida de costo de una venta o de una nota de crédito: el id es el del documento. */
    public static final String SALE = "sale_cost";
    /** Origen de la que la deshace al anular el documento. */
    public static final String SALE_VOID = "sale_void_cost";

    private final PostingService posting;

    public InventoryPostingService(PostingService posting) {
        this.posting = posting;
    }

    /**
     * El costo de lo vendido. Con salidas, costo contra inventario; con entradas
     * (anulación, devolución), al revés con la misma plantilla.
     */
    @Transactional
    public void costOfSale(String sourceType, Long sourceId, String description, String reference,
                           @Nullable String client, List<StockMovement> moved, @Nullable Long costCenterId) {
        BigDecimal costo = value(moved).negate();
        if (costo.signum() == 0) return;
        posting.postCase(PostingCase.POS_COSTO_VENTA, sourceType, sourceId, LocalDate.now(), description, reference,
                client, Map.of("costo", costo), null, costCenterId);
    }

    /** Un ajuste, un conteo o una baja: lo que faltó y lo que sobró, por separado. */
    @Transactional
    public void difference(String sourceType, Long sourceId, String description, @Nullable String reference,
                           List<StockMovement> moved) {
        BigDecimal faltante = value(moved.stream().filter(m -> m.getQuantity().signum() < 0).toList()).negate();
        BigDecimal sobrante = value(moved.stream().filter(m -> m.getQuantity().signum() > 0).toList());
        if (faltante.signum() == 0 && sobrante.signum() == 0) return;
        posting.postCase(PostingCase.INVENTARIO_AJUSTE, sourceType, sourceId, LocalDate.now(), description, reference,
                null, Map.of("faltante", faltante, "sobrante", sobrante), null, null);
    }

    /** La existencia con la que arranca un producto. */
    @Transactional
    public void opening(String sourceType, Long sourceId, String description, @Nullable String reference,
                        List<StockMovement> moved) {
        opening(sourceType, sourceId, description, reference, value(moved));
    }

    /** La de muchos productos a la vez, que ya se sabe cuánto vale: una sola partida. */
    @Transactional
    public void opening(String sourceType, Long sourceId, String description, @Nullable String reference, BigDecimal costo) {
        if (costo.signum() == 0) return;
        posting.postCase(PostingCase.INVENTARIO_INICIAL, sourceType, sourceId, LocalDate.now(), description, reference,
                null, Map.of("costo", costo), null, null);
    }

    /** Falla, diciendo por qué, si hoy no se podría registrar esa partida: para no descubrirlo a media carga. */
    @Transactional
    public void checkOpening() {
        posting.checkReady(PostingCase.INVENTARIO_INICIAL, LocalDate.now());
    }

    /** Lo que valen unos movimientos, con signo: positivo si entró. */
    static BigDecimal value(List<StockMovement> moved) {
        BigDecimal v = BigDecimal.ZERO;
        for (StockMovement m : moved) {
            if (m.getUnitCost() != null) v = v.add(m.getQuantity().multiply(m.getUnitCost()));
        }
        return v.setScale(2, RoundingMode.HALF_UP);
    }
}
