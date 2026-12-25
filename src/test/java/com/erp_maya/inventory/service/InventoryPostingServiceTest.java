package com.erp_maya.inventory.service;

import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.inventory.domain.StockMovement;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryPostingServiceTest {

    private record Partida(PostingCase caso, String origen, Map<String, BigDecimal> montos) {}

    private final List<Partida> partidas = new ArrayList<>();
    private final InventoryPostingService servicio = new InventoryPostingService(
            new PostingService(null, null, null, null, null, null) {
                @Override
                public JournalEntry postCase(PostingCase caso, String tipo, Long id, LocalDate dia, String desc, String ref,
                                             String tercero, Map<String, BigDecimal> montos, Long cuenta, Long centro) {
                    partidas.add(new Partida(caso, tipo, montos));
                    return null;
                }
            });

    private static StockMovement mov(String cantidad, String costo) {
        StockMovement m = new StockMovement();
        m.setQuantity(new BigDecimal(cantidad));
        m.setUnitCost(costo == null ? null : new BigDecimal(costo));
        return m;
    }

    private static void igual(String esperado, BigDecimal v) {
        assertEquals(0, new BigDecimal(esperado).compareTo(v), "se esperaba " + esperado + " y dio " + v);
    }

    @Test
    void laVentaRegistraElCostoYLaDevolucionElMismoAlReves() {
        servicio.costOfSale(InventoryPostingService.SALE, 1L, "x", "y", null, List.of(mov("-2", "5.5"), mov("-1", "4")), null);
        servicio.costOfSale(InventoryPostingService.SALE, 2L, "x", "y", null, List.of(mov("2", "5.5")), null);
        igual("15", partidas.get(0).montos().get("costo"));
        igual("-11", partidas.get(1).montos().get("costo"));
    }

    @Test
    void sinCostoNoHayPartida() {
        servicio.costOfSale(InventoryPostingService.SALE, 1L, "x", "y", null, List.of(mov("-2", null)), null);
        servicio.costOfSale(InventoryPostingService.SALE, 1L, "x", "y", null, List.of(), null);
        servicio.difference("stock_count", 1L, "x", null, List.of(mov("3", null)));
        servicio.opening("stock_adjustment", 1L, "x", null, List.of(mov("3", null)));
        assertTrue(partidas.isEmpty());
    }

    @Test
    void unConteoSeparaLoQueFaltaDeLoQueSobra() {
        servicio.difference("stock_count", 1L, "x", null, List.of(mov("-2", "10"), mov("3", "4"), mov("-1", "2.50")));
        assertEquals(PostingCase.INVENTARIO_AJUSTE, partidas.get(0).caso());
        igual("22.50", partidas.get(0).montos().get("faltante"));
        igual("12", partidas.get(0).montos().get("sobrante"));
    }

    @Test
    void elCostoSeRedondeaUnaSolaVezAlTotal() {
        igual("-1.00", InventoryPostingService.value(List.of(mov("-1", "0.3333"), mov("-1", "0.3333"), mov("-1", "0.3334"))));
    }

    @Test
    void loQueRegresaTomaElCostoPonderadoDeSusSalidas() {
        igual("6", StockService.costoDeSalida(List.of(mov("-1", "3"), mov("-3", "7"), mov("2", "99"), mov("-5", null))));
        assertNull(StockService.costoDeSalida(List.of(mov("-1", null))));
        assertNull(StockService.costoDeSalida(List.of()));
    }
}
