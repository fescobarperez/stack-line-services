package com.erp_maya.security.service;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El límite de intentos del login: por clave, con ventana, y sin crecer para siempre. */
class AttemptLimiterTest {

    private static final Instant AHORA = Instant.parse("2026-12-24T15:00:00Z");
    private static final Instant VENCIDA = AHORA.plus(Duration.ofMinutes(10));

    private final AttemptLimiter limite = new AttemptLimiter(3, Duration.ofMinutes(10));

    private void intenta(String clave, int veces) {
        for (int i = 0; i < veces; i++) limite.add(clave, AHORA);
    }

    @Test
    void bloqueaSoloLaClaveQueAgotoSusIntentos() {
        intenta("190.1.1.1", 2);
        assertFalse(limite.blocked("190.1.1.1", AHORA));

        intenta("190.1.1.1", 1);
        assertTrue(limite.blocked("190.1.1.1", AHORA));
        assertFalse(limite.blocked("190.2.2.2", AHORA));
    }

    @Test
    void alVencerLaVentanaEmpiezaDeCero() {
        intenta("190.1.1.1", 3);
        assertTrue(limite.blocked("190.1.1.1", VENCIDA.minusSeconds(1)));
        assertFalse(limite.blocked("190.1.1.1", VENCIDA));

        limite.add("190.1.1.1", VENCIDA);
        assertFalse(limite.blocked("190.1.1.1", VENCIDA));
    }

    @Test
    void olvidaLasVentanasVencidas() {
        for (int i = 0; i < 1_000; i++) limite.add("ip-" + i, AHORA);
        limite.add("otra", VENCIDA);
        assertEquals(1, limite.size());
    }
}
