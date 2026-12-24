package com.erp_maya.security.service;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** «En línea» es haber dado señales en los últimos minutos, no haber iniciado sesión hoy. */
class PresenceServiceTest {

    private static final Instant AHORA = Instant.parse("2026-12-23T18:00:00Z");

    @Test
    void estaEnLineaSiDioSenalesHacePoco() {
        assertTrue(PresenceService.enLinea(AHORA, AHORA));
        assertTrue(PresenceService.enLinea(AHORA.minusSeconds(120), AHORA));
    }

    @Test
    void dejaDeEstarloAlosTresMinutosYNuncaSiNoHaEntrado() {
        assertFalse(PresenceService.enLinea(AHORA.minusSeconds(180), AHORA));
        assertFalse(PresenceService.enLinea(AHORA.minusSeconds(3600), AHORA));
        assertFalse(PresenceService.enLinea(null, AHORA));
    }
}
