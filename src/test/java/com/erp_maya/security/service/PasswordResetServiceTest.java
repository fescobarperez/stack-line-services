package com.erp_maya.security.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El correo para recuperar la contraseña: lleva el enlace y no deja pasar HTML de los nombres. */
class PasswordResetServiceTest {

    @Test
    void elCorreoLlevaElEnlaceYDiceCuantoDura() {
        String html = PasswordResetService.body("Ana", "Madera Viva", "https://app.gt/activar?t=abc_-1");
        assertTrue(html.contains("href=\"https://app.gt/activar?t=abc_-1\""));
        assertTrue(html.contains("Hola, Ana:"));
        assertTrue(html.contains("Madera Viva"));
        assertTrue(html.contains("una hora"));
    }

    @Test
    void losNombresNoMetenHtml() {
        String html = PasswordResetService.body("<img src=x>", "Pérez & \"Hijos\"", "https://app.gt/activar?t=a");
        assertFalse(html.contains("<img"));
        assertTrue(html.contains("Pérez &amp; &quot;Hijos&quot;"));
    }
}
