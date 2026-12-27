package com.erp_maya.inventory.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Sugerencia de compra: hasta dónde reponer, cobertura y qué consumo cuenta para cada lugar. */
class ReorderRulesTest {

    private static BigDecimal q(String v) {
        return new BigDecimal(v);
    }

    @Test
    void reponerHastaElPuntoDeReordenOElMinimo() {
        assertEquals(0, q("12").compareTo(ReorderRules.sugerido(q("8"), q("10"), q("20"))));
        assertEquals(0, q("6").compareTo(ReorderRules.sugerido(q("4"), q("10"), null)));
        // Un reorden por debajo del mínimo no baja la meta.
        assertEquals(0, q("6").compareTo(ReorderRules.sugerido(q("4"), q("10"), q("5"))));
        assertEquals(0, BigDecimal.ZERO.compareTo(ReorderRules.sugerido(q("25"), q("10"), q("20"))));
    }

    @Test
    void coberturaEnDias() {
        // 30 usados en 30 días: 1 por día; con 12 alcanza para 12 días.
        assertEquals(q("12.0"), ReorderRules.cobertura(q("12"), q("30"), 30));
        assertEquals(q("0.0"), ReorderRules.cobertura(q("-2"), q("30"), 30));
        assertNull(ReorderRules.cobertura(q("12"), BigDecimal.ZERO, 30));
    }

    @Test
    void diasPorDefectoYTope() {
        assertEquals(30, ReorderRules.dias(null));
        assertEquals(1, ReorderRules.dias(0));
        assertEquals(365, ReorderRules.dias(9999));
    }

    @Test
    void queConsumoCuentaParaCadaLugar() {
        // Consultorio 7 de la sucursal 1: solo lo que salió de ahí.
        assertTrue(ReorderRules.enAlcance(1L, 7L, 1L, 7L));
        assertFalse(ReorderRules.enAlcance(1L, 7L, 1L, null));
        // Bodega de la sucursal 1: toda la sucursal, también los consultorios.
        assertTrue(ReorderRules.enAlcance(1L, null, 1L, 7L));
        assertFalse(ReorderRules.enAlcance(1L, null, 2L, null));
        // Mínimo general: todo.
        assertTrue(ReorderRules.enAlcance(null, null, 2L, 9L));
        assertTrue(ReorderRules.CONSUMO.contains("clinical_consumption"));
        assertTrue(ReorderRules.CONSUMO.contains("project_return"));
        assertFalse(ReorderRules.CONSUMO.contains("transfer"));
    }
}
