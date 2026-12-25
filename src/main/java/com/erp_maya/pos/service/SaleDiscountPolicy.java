package com.erp_maya.pos.service;

import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.marketing.dto.PromotionEngineDtos.ApplyRequest;
import com.erp_maya.marketing.dto.PromotionEngineDtos.CartItem;
import com.erp_maya.marketing.service.PromotionEngineService;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * El descuento libre de una venta necesita la autorización que diga la empresa
 * (tipo `pos_discount`). La pedía solo la pantalla del POS: el ERP aceptaba la
 * venta sin ella.
 *
 * Los descuentos de promoción no la piden, pero tienen que serlo: lo que un
 * renglón rebaje de más de lo que dan las promociones cuenta como libre.
 */
@Singleton
public class SaleDiscountPolicy {

    static final String AUTORIZACION = "pos_discount";
    private static final BigDecimal CIEN = BigDecimal.valueOf(100);
    /** El reparto de una promoción entre renglones redondea al centavo. */
    private static final BigDecimal CENTAVO = new BigDecimal("0.01");

    private final AuthorizationGate gate;
    private final PromotionEngineService promotions;

    public SaleDiscountPolicy(AuthorizationGate gate, PromotionEngineService promotions) {
        this.gate = gate;
        this.promotions = promotions;
    }

    /**
     * @param sobreElTotal el descuento de la venta completa, aparte de los de sus renglones
     * @return la autorización que usa la venta; null si no le hizo falta
     */
    public @Nullable Long revisar(Sale venta, BigDecimal sobreElTotal, @Nullable Long autorizacionId) {
        BigDecimal libre = sobreElTotal.max(BigDecimal.ZERO).add(libreEnRenglones(venta));
        if (libre.signum() <= 0) return null;
        // Sobre el precio completo, como lo mide el POS: Q500 de una compra de Q600 es 83 %.
        BigDecimal bruto = venta.getItems().stream().map(SaleDiscountPolicy::importe)
                .filter(v -> v.signum() > 0).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pct = bruto.signum() <= 0 ? CIEN : libre.multiply(CIEN).divide(bruto, 3, RoundingMode.HALF_UP);
        BigDecimal monto = libre.setScale(2, RoundingMode.HALF_UP);
        return gate.exigir(
                new AuthorizationGate.Operacion(AUTORIZACION, monto, null, pct,
                        venta.getBranch() == null ? null : venta.getBranch().getId(), null, null, venta.getDocNumber()),
                autorizacionId,
                nivel -> "Un descuento de Q " + monto.toPlainString() + " (" + AuthorizationGate.pct(pct)
                        + ") requiere autorización de " + nivel + ".");
    }

    private BigDecimal libreEnRenglones(Sale venta) {
        BigDecimal libre = BigDecimal.ZERO;
        Map<Long, BigDecimal> dePromocion = new HashMap<>();
        for (SaleItem i : venta.getItems()) {
            // Un renglón en negativo rebaja la venta igual que un descuento.
            libre = libre.add(importe(i).negate().max(BigDecimal.ZERO));
            if (i.getDiscount().signum() <= 0) continue;
            if (i.getPromotionId() == null || i.getProduct() == null) libre = libre.add(i.getDiscount());
            else dePromocion.merge(i.getProduct().getId(), i.getDiscount(), BigDecimal::add);
        }
        if (dePromocion.isEmpty()) return libre;

        Map<Long, BigDecimal> maximo = promotions.maximoPorProducto(
                new ApplyRequest(carrito(venta), null, venta.getBranch() == null ? null : venta.getBranch().getId()));
        for (var e : dePromocion.entrySet()) {
            BigDecimal exceso = e.getValue().subtract(maximo.getOrDefault(e.getKey(), BigDecimal.ZERO));
            if (exceso.compareTo(CENTAVO) > 0) libre = libre.add(exceso);
        }
        return libre;
    }

    private static BigDecimal importe(SaleItem i) {
        return i.getUnitPrice().multiply(i.getQuantity());
    }

    /** Un renglón por producto, que es como lo calcula el motor. */
    private static List<CartItem> carrito(Sale venta) {
        Map<Long, CartItem> porProducto = new LinkedHashMap<>();
        for (SaleItem i : venta.getItems()) {
            Product p = i.getProduct();
            if (p == null) continue;
            porProducto.merge(p.getId(),
                    new CartItem(p.getId(), p.getName(), p.getCategory() == null ? null : p.getCategory().getName(),
                            i.getQuantity(), i.getUnitPrice()),
                    (a, b) -> new CartItem(a.productId(), a.name(), a.category(),
                            a.quantity().add(b.quantity()), a.unitPrice().max(b.unitPrice())));
        }
        return new ArrayList<>(porProducto.values());
    }
}
