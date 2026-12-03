package com.erp_maya.pos.service;

import com.erp_maya.pos.dto.SaleDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Pago dividido: validar contra el total, resumen y reparto por medio. */
class SalePaymentRulesTest {

    private static SaleDtos.PaymentRequest p(String m, String v) {
        return new SaleDtos.PaymentRequest(m, new BigDecimal(v), null);
    }

    private static final BigDecimal TOTAL = new BigDecimal("185.00");

    @Test
    void sumanElTotalYSeNormalizanLosMedios() {
        List<SalePaymentRules.Pago> r = SalePaymentRules.validar(List.of(p("Efectivo", "100"), p("tarjeta", "85")), TOTAL);
        assertEquals("efectivo", r.get(0).method());
        assertEquals(new BigDecimal("85.00"), r.get(1).amount());
        assertEquals("mixto", SalePaymentRules.resumen(r));
    }

    @Test
    void unSoloMedioNoEsMixto() {
        List<SalePaymentRules.Pago> r = SalePaymentRules.validar(List.of(p("tarjeta", "100"), p("tarjeta", "85")), TOTAL);
        assertEquals("tarjeta", SalePaymentRules.resumen(r));
    }

    @Test
    void rechazaLoQueNoCuadra() {
        assertThrows(IllegalStateException.class, () -> SalePaymentRules.validar(List.of(p("efectivo", "100")), TOTAL));
        assertThrows(IllegalStateException.class, () -> SalePaymentRules.validar(List.of(p("efectivo", "200")), TOTAL));
        assertThrows(IllegalStateException.class, () -> SalePaymentRules.validar(List.of(p("bitcoin", "185")), TOTAL));
        assertThrows(IllegalStateException.class, () -> SalePaymentRules.validar(List.of(p("efectivo", "0"), p("tarjeta", "185")), TOTAL));
        assertThrows(IllegalStateException.class, () -> SalePaymentRules.validar(List.of(p("efectivo", "184.995"), p("tarjeta", "0.005")), TOTAL));
        assertThrows(IllegalStateException.class, () -> SalePaymentRules.validar(List.of(), TOTAL));
    }

    @Test
    void repartePorMedio() {
        Map<String, BigDecimal> m = SalePaymentRules.porMedio(SalePaymentRules.validar(
                List.of(p("efectivo", "100"), p("tarjeta", "50"), p("tarjeta", "35")), TOTAL));
        assertEquals(new BigDecimal("100.00"), m.get("efectivo"));
        assertEquals(new BigDecimal("85.00"), m.get("tarjeta"));
        assertEquals(BigDecimal.ZERO, m.get("transferencia"));
    }

    @Test
    void unaSolaFormaComoSiempre() {
        assertEquals(TOTAL, SalePaymentRules.porMedio("Efectivo", TOTAL).get("efectivo"));
        assertEquals(TOTAL, SalePaymentRules.porMedio("Tarjeta de crédito", TOTAL).get("tarjeta"));
        assertEquals(TOTAL, SalePaymentRules.porMedio("Transferencia", TOTAL).get("transferencia"));
        assertEquals(BigDecimal.ZERO, SalePaymentRules.porMedio("deposito", TOTAL).get("efectivo"));
    }
}
