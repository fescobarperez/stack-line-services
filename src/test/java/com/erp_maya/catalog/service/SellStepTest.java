package com.erp_maya.catalog.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** «Se vende de a». Los mismos casos están en maya-ui/src/lib/cantidades.test.js: si cambia uno, cambia el otro. */
class SellStepTest {

    @Test
    void se_vende() {
        for (String[] c : new String[][]{{"1", "1"}, {"3", "1"}, {"100", "1"}, {"0.5", "0.5"}, {"12.5", "0.5"}, {"0.25", "0.25"},
                {"1.75", "0.25"}, {"12.375", "0.125"}, {"0.001", "0.001"}, {"24", "12"}, {"0.3", "0.1"}, {"1.1", "0.1"}}) {
            assertDoesNotThrow(() -> SellStep.revisar("Cable", new BigDecimal(c[0]), new BigDecimal(c[1])), c[0] + " de " + c[1]);
        }
    }

    @Test
    void no_se_vende() {
        for (String[] c : new String[][]{
                {"0.5", "1", "Martillo se vende por unidad entera"},
                {"1.5", "1", "Martillo se vende por unidad entera"},
                {"0.3", "0.5", "Martillo se vende de 0.5 en 0.5"},
                {"12.6", "0.25", "Martillo se vende de 0.25 en 0.25"},
                {"6", "12", "Martillo se vende de 12 en 12"},
                {"0", "1", "La cantidad de Martillo debe ser mayor que cero"},
                {"-2", "1", "La cantidad de Martillo debe ser mayor que cero"},
                {"1.0005", "0.5", "La cantidad de Martillo admite hasta 3 decimales"}}) {
            assertEquals(c[2], assertThrows(IllegalStateException.class,
                    () -> SellStep.revisar("Martillo", new BigDecimal(c[0]), new BigDecimal(c[1]))).getMessage());
        }
    }

    @Test
    void los_ceros_de_mas_no_son_decimales() {
        assertDoesNotThrow(() -> SellStep.revisar("Cable", new BigDecimal("2.0000"), new BigDecimal("1.000")));
        assertEquals("0.500", SellStep.valido(new BigDecimal("0.50000")).toPlainString());
    }

    @Test
    void un_paso_imposible_no_se_guarda() {
        for (String paso : new String[]{"0", "-1", "0.0005", "1000001"}) {
            assertThrows(IllegalStateException.class, () -> SellStep.valido(new BigDecimal(paso)), paso);
        }
    }
}
