package com.erp_maya.salud.service;

import com.erp_maya.salud.dto.CajaClinicaDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reglas de la Caja de la clínica: lista de insumos lista, concepto, a quién facturar, cambio de precio y saldo a favor. */
class CajaClinicaRulesTest {

    @Test
    void conLaListaPendienteNoSeFacturaSiLaEmpresaLoExige() {
        assertFalse(CajaClinicaRules.listo("pendiente", true));
        assertFalse(CajaClinicaRules.listo(null, true));
        assertTrue(CajaClinicaRules.listo("registrados", true));
        assertTrue(CajaClinicaRules.listo("sin_insumos", true));
        assertTrue(CajaClinicaRules.listo("pendiente", false));
    }

    @Test
    void elConceptoLlevaAlPacienteSoloConVarios() {
        assertEquals("Consulta", CajaClinicaRules.concepto("Consulta", "Ana", false));
        assertEquals("Consulta · Ana", CajaClinicaRules.concepto("Consulta", "Ana", true));
        assertEquals(200, CajaClinicaRules.concepto("x".repeat(250), null, false).length());
    }

    private static CajaClinicaDtos.BillTo b(long id, String kind) {
        return new CajaClinicaDtos.BillTo(id, "C" + id, null, kind);
    }

    @Test
    void porDefectoElResponsableSiLaEmpresaLoPrefiere() {
        List<CajaClinicaDtos.BillTo> ops = List.of(b(9, "responsable"), b(1, "paciente"), CajaClinicaRules.cf());
        assertEquals(9L, CajaClinicaRules.porDefecto(ops, "responsable").clientId());
        assertEquals(1L, CajaClinicaRules.porDefecto(ops, "paciente").clientId());
    }

    @Test
    void sinResponsableVaAlPaciente() {
        List<CajaClinicaDtos.BillTo> ops = List.of(b(1, "paciente"), CajaClinicaRules.cf());
        assertEquals(1L, CajaClinicaRules.porDefecto(ops, "responsable").clientId());
    }

    @Test
    void cambiarPrecioODescontarPidePermiso() {
        BigDecimal lista = new BigDecimal("250");
        assertFalse(CajaClinicaRules.cambiaPrecio(null, lista, null));
        assertFalse(CajaClinicaRules.cambiaPrecio(new BigDecimal("250.00"), lista, BigDecimal.ZERO));
        assertTrue(CajaClinicaRules.cambiaPrecio(new BigDecimal("200"), lista, null));
        assertTrue(CajaClinicaRules.cambiaPrecio(null, lista, new BigDecimal("10")));
        assertTrue(CajaClinicaRules.cambiaPrecio(new BigDecimal("100"), null, null));
    }

    @Test
    void noRepiteElMismoCliente() {
        List<CajaClinicaDtos.BillTo> ops = new ArrayList<>();
        CajaClinicaRules.agregar(ops, b(9, "responsable"));
        CajaClinicaRules.agregar(ops, b(9, "paciente"));
        assertEquals(1, ops.size());
    }

    private static BigDecimal m(String v) { return new BigDecimal(v); }

    private static List<BigDecimal> ms(String... v) { return java.util.Arrays.stream(v).map(BigDecimal::new).toList(); }

    @Test
    void elSaldoDeUnPacienteSoloPagaSusCitas() {
        // Paciente 1 con Q100 y dos citas de Q60; paciente 2 sin saldo y una de Q80.
        List<Long> pacientes = List.of(1L, 1L, 2L);
        List<BigDecimal> totales = ms("60", "60", "80");
        Map<Long, BigDecimal> saldos = Map.of(1L, m("100"));
        assertEquals(m("100.00"), CajaClinicaRules.aplicable(pacientes, totales, saldos));
        assertEquals(ms("60.00", "40.00", "0.00"), CajaClinicaRules.repartirSaldo(m("100"), pacientes, totales, saldos));
        assertEquals(ms("50.00", "0.00", "0.00"), CajaClinicaRules.repartirSaldo(m("50"), pacientes, totales, saldos));
        IllegalStateException e = assertThrows(IllegalStateException.class,
                () -> CajaClinicaRules.repartirSaldo(m("100.01"), pacientes, totales, saldos));
        assertTrue(e.getMessage().contains("Q100.00"));
    }

    @Test
    void elSaldoNoPasaDeLoQueSumanLasCitas() {
        Map<Long, BigDecimal> saldos = Map.of(1L, m("500"), 2L, m("-5"));
        assertEquals(m("75.00"), CajaClinicaRules.aplicable(List.of(1L, 2L), ms("75", "40"), saldos));
        assertEquals(ms("0.00", "0.00"), CajaClinicaRules.repartirSaldo(null, List.of(1L, 2L), ms("75", "40"), saldos));
    }

    @Test
    void elSaldoSeDescuentaRenglonPorRenglon() {
        // Consulta Q150 con Q20 de descuento, insumo Q30: Q140 cubren la consulta y Q10 del insumo.
        assertEquals(ms("130.00", "10.00"), CajaClinicaRules.descontarSaldo(m("140"), ms("150", "30"), ms("20", "0")));
        // Un renglón con fracciones deja el centavo en la factura.
        assertEquals(ms("3.33"), CajaClinicaRules.descontarSaldo(m("3.34"), ms("3.335"), ms("0")));
        assertEquals(ms("0.00", "0.00"), CajaClinicaRules.descontarSaldo(BigDecimal.ZERO, ms("10", "5"), ms("0", "0")));
    }
}
