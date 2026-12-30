package com.erp_maya.fel.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DteRulesTest {

    @Test
    void cadaRenglonDiceLoQueSeCobro() {
        List<Dte.Renglon> r = DteRules.renglones(List.of(
                linea("2", "50.00", "0", "100.00"), linea("1", "80.00", "5.00", "75.00")), dinero("175.00"));
        assertEquals(dinero("50.00"), r.get(0).precio());
        assertEquals(dinero("75.00"), r.get(1).total());
        assertEquals(0, r.get(1).descuento().compareTo(dinero("5")));
        assertCuadran(r, "175.00");
    }

    @Test
    void conFraccionesElPrecioSeAjustaALoCobrado() {
        // 12.375 m × 8.15 = 100.85625: se cobró 100.86.
        List<Dte.Renglon> r = DteRules.renglones(List.of(linea("12.375", "8.15", "0", "100.86")), dinero("100.86"));
        assertEquals(new BigDecimal("8.150303"), r.get(0).precio());
        assertCuadran(r, "100.86");
    }

    @Test
    void elDescuentoDelDocumentoSeReparteEntreLosRenglonesSinPerderCentavos() {
        List<Dte.Renglon> r = DteRules.renglones(List.of(linea("1", "33.33", "0", "33.33"), linea("1", "33.33", "0", "33.33"),
                linea("1", "33.34", "0", "33.34")), dinero("90.00"));
        assertCuadran(r, "90.00");
        r.forEach(x -> assertTrue(x.descuento().signum() > 0 && x.total().signum() > 0));

        // Regalado por completo: ninguno queda en negativo.
        List<Dte.Renglon> gratis = DteRules.renglones(List.of(linea("1", "10.00", "0", "10.00"), linea("3", "0.01", "0", "0.03")), dinero("0.00"));
        assertCuadran(gratis, "0.00");
        gratis.forEach(x -> assertEquals(0, x.total().signum()));
        assertThrows(IllegalStateException.class, () -> DteRules.renglones(List.of(linea("1", "10", "0", "10.00")), dinero("11.00")));
    }

    @Test
    void laBaseYElIvaSumanElTotal() {
        assertEquals(new BigDecimal("89.285714"), DteRules.base(dinero("100.00")));
    }

    @Test
    void laUnidadVaEnTresLetras() {
        assertEquals("UNI", DteRules.unidad("Unidad"));
        assertEquals("CAJ", DteRules.unidad("Caja de 100"));
        assertEquals("GAL", DteRules.unidad(" galón "));
        assertEquals("M", DteRules.unidad("m"));
        assertEquals("UNI", DteRules.unidad(null));
        assertEquals("UNI", DteRules.unidad("1/2"));
    }

    @Test
    void seFacturaAUnNitAUnDpiOAConsumidorFinal() {
        assertEquals(new Dte.Receptor("77454820", false, "Digifact"), DteRules.receptor("7745482-0", " Digifact "));
        assertEquals(new Dte.Receptor("CF", false, "CONSUMIDOR FINAL"), DteRules.receptor("C/F", null));
        assertEquals(new Dte.Receptor("CF", false, "Ana López"), DteRules.receptor("", "Ana López"));
        assertTrue(DteRules.receptor(dpiValido(), "Ana").dpi());
        String m = assertThrows(IllegalStateException.class, () -> DteRules.receptor("1234567-1", "Ferretería")).getMessage();
        assertTrue(m.contains("1234567-1 de Ferretería"), m);
    }

    @Test
    void unDpiSeRevisaComoTal() {
        assertTrue(NitGuatemala.esDpi(dpiValido()));
        assertFalse(NitGuatemala.esDpi("1234567880101"), "verificador");
        assertFalse(NitGuatemala.esDpi(dpiValido().substring(0, 9) + "9901"), "departamento 99");
        assertFalse(NitGuatemala.esDpi("77454820"));
    }

    @Test
    void lasFrasesSeImprimenComoLasPideLaSat() {
        assertEquals("Sujeto a retención definitiva ISR", DteRules.textoDe(DteRules.frases(2, false)));
        assertEquals("Sujeto a pagos trimestrales ISR. Agente de Retención del IVA", DteRules.textoDe(DteRules.frases(1, true)));
    }

    /** Inventado, con su verificador calculado. */
    private static String dpiValido() {
        String ocho = "12345678";
        int suma = 0;
        for (int i = 0; i < 8; i++) suma += Character.digit(ocho.charAt(i), 10) * (i + 2);
        return ocho + (suma % 11) + "0101";
    }

    private static void assertCuadran(List<Dte.Renglon> renglones, String total) {
        assertEquals(0, renglones.stream().map(Dte.Renglon::total).reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(dinero(total)));
        for (Dte.Renglon r : renglones) {
            assertEquals(0, r.precio().multiply(r.cantidad()).subtract(r.descuento()).setScale(2, RoundingMode.HALF_UP).compareTo(r.total()),
                    r.toString());
        }
    }

    private static DteRules.Linea linea(String cantidad, String precio, String descuento, String total) {
        return new DteRules.Linea(false, "Algo", new BigDecimal(cantidad), "Unidad", new BigDecimal(precio), new BigDecimal(descuento), dinero(total));
    }

    private static BigDecimal dinero(String v) {
        return new BigDecimal(v);
    }
}
