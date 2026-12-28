package com.erp_maya.uom.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La unidad de compra de un producto: cuántas unidades de existencia trae. */
class PurchaseUnitTest {

    @Test
    void sin_unidad_de_compra_se_compra_como_se_guarda() {
        assertEquals(BigDecimal.ONE, UomService.factorDeCompra(null, new BigDecimal("24")));
        assertEquals(BigDecimal.ONE, UomService.factorDeCompra(null, null));
    }

    @Test
    void con_unidad_vale_lo_que_trae() {
        assertEquals(0, new BigDecimal("24").compareTo(UomService.factorDeCompra("Caja", new BigDecimal("24.000"))));
        assertEquals(0, new BigDecimal("0.453592").compareTo(UomService.factorDeCompra("Libra", new BigDecimal("0.4535924"))));
    }

    @Test
    void sin_cantidad_o_con_una_imposible_no_se_guarda() {
        for (String factor : new String[]{"0", "-3", "0.0000001"}) {
            var e = assertThrows(IllegalStateException.class, () -> UomService.factorDeCompra("Caja", new BigDecimal(factor)));
            assertTrue(e.getMessage().contains("Caja"), e.getMessage());
        }
        assertThrows(IllegalStateException.class, () -> UomService.factorDeCompra("Caja", null));
        assertThrows(IllegalStateException.class, () -> UomService.factorDeCompra("Caja", new BigDecimal("1000001")));
    }
}
