package com.erp_maya.security.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Personal por WhatsApp: el teléfono del usuario, cómo se compara y el permiso para los avisos. */
class WhatsAppStaffRulesTest {

    @Test
    void elTelefonoSeGuardaSoloConDigitos() {
        assertEquals("50255551234", WhatsAppStaffRules.normalizar("+502 5555-1234"));
        assertEquals("55551234", WhatsAppStaffRules.normalizar("5555 1234"));
        assertNull(WhatsAppStaffRules.normalizar("  "));
        assertThrows(IllegalStateException.class, () -> WhatsAppStaffRules.normalizar("1234"));
        assertThrows(IllegalStateException.class, () -> WhatsAppStaffRules.normalizar("1234567890123456"));
    }

    @Test
    void seReconocePorLosUltimosOchoDigitos() {
        // El wa_id trae el código de país; el usuario pudo guardarlo sin él.
        assertEquals("55551234", WhatsAppStaffRules.ultimos("50255551234"));
        assertEquals("55551234", WhatsAppStaffRules.ultimos("5555-1234"));
        assertNull(WhatsAppStaffRules.ultimos("123"));
    }

    @Test
    void elPermisoDelRol() {
        assertTrue(WhatsAppStaffRules.tienePermiso(List.of("inventory|ver"), "inventory|ver"));
        assertTrue(WhatsAppStaffRules.tienePermiso(List.of("*"), "inventory|ver"));
        assertFalse(WhatsAppStaffRules.tienePermiso(List.of("inventory|crear"), "inventory|ver"));
        assertFalse(WhatsAppStaffRules.tienePermiso(null, "inventory|ver"));
    }
}
