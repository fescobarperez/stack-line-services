package com.erp_maya.catalog.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.dto.ProductRequest.SaleUnit;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Las cuentas y las reglas de las unidades de venta, sin base de datos. */
class ProductSaleUnitsTest {

    private final Product clavo = clavo();

    @Test
    void lo_que_sale_de_la_existencia_y_lo_que_cuesta() {
        assertEquals(new BigDecimal("200.000"), ProductSaleUnits.inStock(n("2"), n("100")));
        assertEquals(new BigDecimal("0.025"), ProductSaleUnits.inStock(n("1"), n("0.0254")));
        ProductSaleUnit quintal = new ProductSaleUnit();
        quintal.setFactor(n("100"));
        assertEquals(new BigDecimal("650.00"), ProductSaleUnits.price(clavo, quintal), "sin precio propio, 100 × 6.50");
        quintal.setPrice(n("590"));
        assertEquals(n("590"), ProductSaleUnits.price(clavo, quintal));
    }

    @Test
    void lo_que_no_se_puede_guardar() {
        assertDoesNotThrow(() -> ProductSaleUnits.revisar(clavo, List.of(unidad("Quintal", "100", null), unidad("Caja", "25", true))));
        assertEquals("Libra ya es la unidad de la existencia; no hace falta agregarla", error(unidad(" libra ", "1", null)));
        assertEquals("La unidad caja está repetida", error(unidad("Caja", "25", null), unidad("caja", "50", null)));
        assertEquals("Escribe el nombre de cada unidad de venta", error(unidad(" ", "2", null)));
        assertEquals("Escribe cuánto trae Caja: un número mayor que cero", error(unidad("Caja", "0", null)));
        assertEquals("Escribe cuánto trae Caja: un número mayor que cero", error(unidad("Caja", null, null)));
        assertEquals("Solo una unidad puede ser la que propone la caja", error(unidad("Caja", "25", true), unidad("Quintal", "100", true)));
        assertEquals("El precio de Caja no es válido", error(new SaleUnit(null, "Caja", n("25"), n("-1"), null, null, null)));
        assertThrows(IllegalStateException.class, () -> ProductSaleUnits.revisar(clavo, List.of(unidad("Grano", "0.0001", null))),
                "vender uno no descontaría nada");
    }

    private String error(SaleUnit... unidades) {
        return assertThrows(IllegalStateException.class, () -> ProductSaleUnits.revisar(clavo, List.of(unidades))).getMessage();
    }

    private static SaleUnit unidad(String nombre, String trae, Boolean propone) {
        return new SaleUnit(null, nombre, trae == null ? null : n(trae), null, null, propone, null);
    }

    private static Product clavo() {
        Product p = new Product();
        p.setName("Clavo");
        p.setUnit("Libra");
        p.setPrice(n("6.50"));
        return p;
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }
}
