package com.erp_maya.fel.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El dígito verificador evita gastar una consulta en un NIT mal tecleado. */
class NitGuatemalaTest {

    @Test
    void aceptaNitsConElVerificadorCorrecto() {
        assertTrue(NitGuatemala.esValido("44653948"));   // el del ejemplo de Digifact
        assertTrue(NitGuatemala.esValido("576937-K"));   // verificador 10 → K
        assertTrue(NitGuatemala.esValido("1234567-9"));
        assertTrue(NitGuatemala.esValido(" 4465 394-8 "));
        assertTrue(NitGuatemala.esValido("576937k"));
    }

    @Test
    void rechazaUnVerificadorQueNoCuadra() {
        assertFalse(NitGuatemala.esValido("1234567-8"));
        assertFalse(NitGuatemala.esValido("44653947"));
        assertFalse(NitGuatemala.esValido("576937-0"));
    }

    @Test
    void rechazaLoQueNoTieneFormaDeNit() {
        assertFalse(NitGuatemala.esValido(""));
        assertFalse(NitGuatemala.esValido(null));
        assertFalse(NitGuatemala.esValido("CF"));
        assertFalse(NitGuatemala.esValido("ABC-1"));
        assertFalse(NitGuatemala.esValido("1234567890123-4"));
    }

    @Test
    void normalizaElConsumidorFinal() {
        assertTrue(NitGuatemala.esConsumidorFinal("c/f"));
        assertTrue(NitGuatemala.esConsumidorFinal("C.F."));
        assertEquals("44653948", NitGuatemala.normalizar(" 4465394-8 "));
    }

    @Test
    void rellenaA12ComoLoPideDigifact() {
        assertEquals("000044653948", NitGuatemala.rellenar12("4465394-8"));
        assertEquals("00000576937K", NitGuatemala.rellenar12("576937-K"));
        assertThrows(IllegalStateException.class, () -> NitGuatemala.rellenar12("1234567890123"));
    }
}
