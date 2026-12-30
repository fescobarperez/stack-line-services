package com.erp_maya.pos.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.service.ProductSaleUnits;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import com.erp_maya.pricing.service.PriceService;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Lo que debía costar cada renglón de una venta, según la ficha, la lista del cliente y la cantidad. */
@Singleton
public class SalePrices {

    private final PriceService prices;
    private final ProductSaleUnits saleUnits;

    public SalePrices(PriceService prices, ProductSaleUnits saleUnits) {
        this.prices = prices;
        this.saleUnits = saleUnits;
    }

    /** Un producto en una de sus unidades. */
    private record Clave(Long productId, @Nullable Long saleUnitId) {}

    /** El precio de cada renglón, en su orden; nulo en los que no son de un producto. */
    public List<BigDecimal> de(Sale venta) {
        // Dos renglones de 6 son 12: el volumen no depende de cómo se escribió la venta.
        Map<Clave, BigDecimal> cantidades = new HashMap<>();
        for (SaleItem i : venta.getItems()) {
            if (i.getProduct() != null) cantidades.merge(clave(i), i.getQuantity(), BigDecimal::add);
        }
        List<Long> ids = cantidades.keySet().stream().map(Clave::productId).distinct().toList();
        PriceService.Precios precios = prices.de(ids, prices.listaDe(venta.getClient()));
        Map<Long, List<ProductSaleUnit>> unidades = saleUnits.of(ids);
        List<BigDecimal> out = new ArrayList<>();
        for (SaleItem i : venta.getItems()) {
            Product p = i.getProduct();
            if (p == null) {
                out.add(null);
                continue;
            }
            ProductSaleUnit u = i.getSaleUnitId() == null ? null : unidades.getOrDefault(p.getId(), List.of()).stream()
                    .filter(x -> x.getId().equals(i.getSaleUnitId())).findFirst().orElseThrow();
            out.add(precios.precio(p, u, cantidades.get(clave(i))));
        }
        return out;
    }

    private static Clave clave(SaleItem i) {
        return new Clave(i.getProduct().getId(), i.getSaleUnitId());
    }
}
