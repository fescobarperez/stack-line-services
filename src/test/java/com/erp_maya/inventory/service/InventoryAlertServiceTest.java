package com.erp_maya.inventory.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** El tipo de alerta por mínimo: debajo del mínimo es rojo; debajo del reorden, amarillo. */
class InventoryAlertServiceTest {

    private static BigDecimal q(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    @Test
    void debajoDelMinimoGanaAlReorden() {
        assertEquals("below_min", InventoryAlertService.tipoDeMinimo(q("4"), q("8"), q("12")));
    }

    @Test
    void reponerHastaElReordenQuitaLaAlerta() {
        assertEquals("reorder", InventoryAlertService.tipoDeMinimo(q("11"), q("5"), q("12")));
        assertNull(InventoryAlertService.tipoDeMinimo(q("12"), q("5"), q("12")));
    }

    @Test
    void sinMinimoNiReordenNoAvisa() {
        assertNull(InventoryAlertService.tipoDeMinimo(q("0"), q("0"), null));
        assertEquals("below_min", InventoryAlertService.tipoDeMinimo(q("7.5"), q("8"), null));
        assertNull(InventoryAlertService.tipoDeMinimo(q("8"), q("8"), null));
    }
}
