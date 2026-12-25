package com.erp_maya.security.service;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cuenta intentos por clave (una IP, un usuario). Al llegar al máximo, esa
 * clave espera a que venza su ventana.
 *
 * Vive en memoria: el ERP corre en una sola instancia y perder la cuenta al
 * reiniciar no abre nada que no estuviera abierto.
 */
final class AttemptLimiter {

    /** Desde aquí, cada intento aprovecha para olvidar las ventanas vencidas. */
    private static final int CLEAN_FROM = 1_000;

    private record Window(int attempts, Instant endsAt) {}

    private final int max;
    private final Duration window;
    private final Map<String, Window> byKey = new ConcurrentHashMap<>();

    AttemptLimiter(int max, Duration window) {
        this.max = max;
        this.window = window;
    }

    boolean blocked(String key, Instant now) {
        Window w = byKey.get(key);
        return w != null && now.isBefore(w.endsAt()) && w.attempts() >= max;
    }

    void add(String key, Instant now) {
        if (byKey.size() >= CLEAN_FROM) byKey.values().removeIf(w -> !now.isBefore(w.endsAt()));
        byKey.merge(key, new Window(1, now.plus(window)), (w, first) ->
                now.isBefore(w.endsAt()) ? new Window(w.attempts() + 1, w.endsAt()) : first);
    }

    int size() {
        return byKey.size();
    }
}
