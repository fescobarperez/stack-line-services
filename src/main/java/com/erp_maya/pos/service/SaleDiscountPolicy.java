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
 *
 * También cuenta como libre un precio más bajo que el de la ficha: si no, bastaba
 * con cambiarlo en la petición para rebajar sin autorización. Uno más alto se rechaza.
 */
@Singleton
public class SaleDiscountPolicy {

    static final String AUTORIZACION = "pos_discount";
    private static final BigDecimal CIEN = BigDecimal.valueOf(100);
    /** El reparto de una promoción entre renglones redondea al centavo. */
    private static final BigDecimal CENTAVO = new BigDecimal("0.01");

    private final AuthorizationGate gate;
    private final PromotionEngineService promotions;
    private final SalePrices prices;

    public SaleDiscountPolicy(AuthorizationGate gate, PromotionEngineService promotions, SalePrices prices) {
        this.gate = gate;
        this.promotions = promotions;
        this.prices = prices;
    }

    /**
     * @param sobreElTotal el descuento de la venta completa, aparte de los de sus renglones
     * @return la autorización que usa la venta; null si no le hizo falta
     */
    public @Nullable Long revisar(Sale venta, BigDecimal sobreElTotal, @Nullable Long autorizacionId) {
        List<BigDecimal> precios = prices.de(venta);
        BigDecimal libre = sobreElTotal.max(BigDecimal.ZERO).add(bajoElPrecio(venta, precios)).add(libreEnRenglones(venta));
        if (libre.signum() <= 0) return null;
        // Sobre el precio completo, como lo mide el POS: Q500 de una compra de Q600 es 83 %.
        BigDecimal bruto = BigDecimal.ZERO;
        for (int k = 0; k < precios.size(); k++) {
            SaleItem i = venta.getItems().get(k);
            bruto = bruto.add((precios.get(k) == null ? importe(i) : precios.get(k).multiply(i.getQuantity())).max(BigDecimal.ZERO));
        }
        BigDecimal pct = bruto.signum() <= 0 ? CIEN : libre.multiply(CIEN).divide(bruto, 3, RoundingMode.HALF_UP);
        BigDecimal monto = libre.setScale(2, RoundingMode.HALF_UP);
        return gate.exigir(
                new AuthorizationGate.Operacion(AUTORIZACION, monto, null, pct,
                        venta.getBranch() == null ? null : venta.getBranch().getId(), null, null, venta.getDocNumber()),
                autorizacionId,
                nivel -> "Un descuento de Q " + monto.toPlainString() + " (" + AuthorizationGate.pct(pct)
                        + ") requiere autorización de " + nivel + ".");
    }

    /** Lo que se cobra de menos por poner un precio más bajo que el que le toca al cliente. */
    private static BigDecimal bajoElPrecio(Sale venta, List<BigDecimal> precios) {
        BigDecimal rebaja = BigDecimal.ZERO;
        for (int k = 0; k < precios.size(); k++) {
            if (precios.get(k) == null) continue;
            SaleItem i = venta.getItems().get(k);
            BigDecimal deMenos = precios.get(k).subtract(i.getUnitPrice());
            // Una nota de débito cobra justo lo que faltó: ahí el precio no es el de la ficha.
            if (deMenos.signum() < 0 && !"NDEB".equals(venta.getDocType())) {
                throw new IllegalStateException("El precio de " + i.getProduct().getName()
                        + (i.getSaleUnitId() == null ? "" : " (" + i.getUnitName() + ")") + " es Q " + plano(precios.get(k))
                        + ", no Q " + plano(i.getUnitPrice()) + ". Actualiza los precios de la venta antes de cobrar.");
            }
            rebaja = rebaja.add(deMenos.max(BigDecimal.ZERO).multiply(i.getQuantity()));
        }
        return rebaja;
    }

    private static String plano(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }

    private BigDecimal libreEnRenglones(Sale venta) {
        BigDecimal libre = BigDecimal.ZERO;
        Map<Renglon, BigDecimal> dePromocion = new HashMap<>();
        for (SaleItem i : venta.getItems()) {
            // Un renglón en negativo rebaja la venta igual que un descuento. El de un producto ya se contó por su precio.
            if (i.getProduct() == null) libre = libre.add(importe(i).negate().max(BigDecimal.ZERO));
            if (i.getDiscount().signum() <= 0) continue;
            if (i.getPromotionId() == null || i.getProduct() == null) libre = libre.add(i.getDiscount());
            else dePromocion.merge(Renglon.de(i), i.getDiscount(), BigDecimal::add);
        }
        if (dePromocion.isEmpty()) return libre;

        Map<Renglon, CartItem> carrito = carrito(venta);
        List<BigDecimal> maximo = promotions.maximoPorRenglon(new ApplyRequest(new ArrayList<>(carrito.values()), null,
                venta.getBranch() == null ? null : venta.getBranch().getId()));
        int k = 0;
        for (Renglon r : carrito.keySet()) {
            BigDecimal exceso = dePromocion.getOrDefault(r, BigDecimal.ZERO).subtract(maximo.get(k++));
            if (exceso.compareTo(CENTAVO) > 0) libre = libre.add(exceso);
        }
        return libre;
    }

    private static BigDecimal importe(SaleItem i) {
        return i.getUnitPrice().multiply(i.getQuantity());
    }

    /** Un producto en una de sus unidades: así van los renglones en la caja. */
    private record Renglon(Long productId, @Nullable Long saleUnitId) {
        static Renglon de(SaleItem i) { return new Renglon(i.getProduct().getId(), i.getSaleUnitId()); }
    }

    /** El carrito como lo tenía la caja al pedir las promociones: un renglón por producto y unidad. */
    private static Map<Renglon, CartItem> carrito(Sale venta) {
        Map<Renglon, CartItem> out = new LinkedHashMap<>();
        for (SaleItem i : venta.getItems()) {
            Product p = i.getProduct();
            if (p == null) continue;
            out.merge(Renglon.de(i),
                    new CartItem(p.getId(), p.getName(), p.getCategory() == null ? null : p.getCategory().getName(),
                            i.getQuantity(), i.getUnitPrice(), i.getSaleUnitId()),
                    (a, b) -> new CartItem(a.productId(), a.name(), a.category(),
                            a.quantity().add(b.quantity()), a.unitPrice().max(b.unitPrice()), a.saleUnitId()));
        }
        return out;
    }
}
