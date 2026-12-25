package com.erp_maya.inventory.service;

import com.erp_maya.catalog.domain.Product;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AverageCostTest {

    private static BigDecimal n(String v) { return v == null ? null : new BigDecimal(v); }

    private static void promedio(String esperado, String hay, String prom, String cantidad, String costo) {
        BigDecimal r = AverageCost.next(n(hay), n(prom), n(cantidad), n(costo));
        assertEquals(0, n(esperado).compareTo(r), "se esperaba " + esperado + " y dio " + r);
    }

    @Test
    void unaCompraPromediaConLoQueYaHabia() {
        promedio("0.2805", "64", "0.25", "100", "0.30");
    }

    @Test
    void sinExistenciaPreviaElPromedioEsElCostoDeLoQueEntra() {
        promedio("8", "0", "5", "10", "8");
        promedio("8", "10", null, "10", "8");
    }

    @Test
    void conExistenciaNegativaNoSePromediaContraUnaBaseQueNoExiste() {
        promedio("8", "-4", "5", "10", "8");
    }

    @Test
    void loQueRegresaASuCostoDejaElPromedioComoEstaba() {
        // Habia 10 a Q5, salieron 4 y se compraron 6 a Q8: promedio 6.50. Regresan las 4 a Q5.
        promedio("6.125", "12", "6.5", "4", "5");
    }

    @Test
    void unaSalidaASuPropioCostoAjustaElPromedioDeLoQueQueda() {
        // 16 con promedio 6.125; vuelven a salir 4 a Q5: queda el 6.50 de antes.
        promedio("6.5", "16", "6.125", "-4", "5");
    }

    @Test
    void unaSalidaNuncaDejaUnPromedioEnCeroNiNegativo() {
        promedio("5", "4", "5", "-4", "5");
        promedio("2", "10", "2", "-5", "9");
        assertNull(AverageCost.next(n("0"), null, n("-3"), n("5")));
    }

    @Test
    void elCostoDeHoyEsElPromedioYSinCompraElDeLaFicha() {
        Product p = new Product();
        assertNull(AverageCost.of(p));
        p.setCost(n("7"));
        assertEquals(n("7"), AverageCost.of(p));
        p.setAvgCost(n("6.50"));
        assertEquals(n("6.50"), AverageCost.of(p));
        p.setAvgCost(BigDecimal.ZERO);
        assertEquals(n("7"), AverageCost.of(p));
    }
}
