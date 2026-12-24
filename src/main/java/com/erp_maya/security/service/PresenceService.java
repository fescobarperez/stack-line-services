package com.erp_maya.security.service;

import com.erp_maya.security.repository.UserRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.time.Duration;
import java.time.Instant;

/**
 * Quién está usando el sistema ahora. La app pide los contadores del menú cada
 * minuto mientras está abierta, y esa petición renueva `last_seen_at`; antes
 * solo se anotaba al iniciar sesión y no decía si la persona seguía ahí.
 */
@Singleton
public class PresenceService {

    /** Tres latidos: perder uno (pestaña en segundo plano, red lenta) no desconecta a nadie. */
    static final Duration VENTANA = Duration.ofMinutes(3);
    /** Con varias pestañas abiertas basta una escritura por usuario en este lapso. */
    static final Duration CADA = Duration.ofSeconds(45);

    private final UserRepository users;

    public PresenceService(UserRepository users) {
        this.users = users;
    }

    @Transactional
    public void latido(Long companyId, Long userId) {
        if (companyId == null || userId == null) return;
        Instant ahora = Instant.now();
        users.updateLastSeen(userId, companyId, ahora, ahora.minus(CADA));
    }

    /** ¿Dio señales hace poco? */
    public static boolean enLinea(Instant ultima, Instant ahora) {
        return ultima != null && ultima.isAfter(ahora.minus(VENTANA));
    }
}
