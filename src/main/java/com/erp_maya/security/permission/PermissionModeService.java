package com.erp_maya.security.permission;

import com.erp_maya.platform.domain.CompanySubscription;
import com.erp_maya.platform.repository.CompanySubscriptionRepository;
import com.erp_maya.platform.service.SubscriptionService;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * El modo de los permisos de cada empresa: el de su suscripción si Stackline
 * lo fijó en la consola; si no, el del servidor (PERMISSIONS_MODE, «audit»
 * por defecto). El filtro lo pide en cada request, así que va con caché corto.
 */
@Singleton
public class PermissionModeService {

    static final Duration TTL = Duration.ofSeconds(30);

    private record Cached(Optional<PermissionMode> override, Instant at) {}

    private final CompanySubscriptionRepository subscriptions;
    private final SubscriptionService subscriptionService;
    private final PermissionMode defaultMode;
    private final ConcurrentHashMap<Long, Cached> cache = new ConcurrentHashMap<>();

    public PermissionModeService(CompanySubscriptionRepository subscriptions,
                                 SubscriptionService subscriptionService,
                                 @Value("${erp.permissions.default-mode:audit}") String defaultMode) {
        this.subscriptions = subscriptions;
        this.subscriptionService = subscriptionService;
        PermissionMode m = PermissionMode.parse(defaultMode);
        if (m == null) {
            throw new IllegalStateException("erp.permissions.default-mode está vacío: usa audit o enforce");
        }
        this.defaultMode = m;
    }

    public PermissionMode defaultMode() {
        return defaultMode;
    }

    /** El modo que rige para la empresa. */
    public PermissionMode mode(Long companyId) {
        PermissionMode o = override(companyId);
        return o != null ? o : defaultMode;
    }

    /** El modo propio de la empresa, o null si usa el del servidor. */
    public @Nullable PermissionMode override(Long companyId) {
        Instant now = Instant.now();
        Cached c = cache.get(companyId);
        if (c == null || now.isAfter(c.at().plus(TTL))) {
            Optional<PermissionMode> o = subscriptions.findById(companyId)
                    .map(s -> PermissionMode.parse(s.getPermissionsMode()));
            c = new Cached(o, now);
            cache.put(companyId, c);
        }
        return c.override().orElse(null);
    }

    /** Fija el modo propio de la empresa; null la devuelve al del servidor. */
    @Transactional
    public void setOverride(Long companyId, @Nullable PermissionMode mode, String operator) {
        CompanySubscription s = subscriptionService.subscription(companyId);
        s.setPermissionsMode(mode == null ? null : mode.code());
        s.setUpdatedBy(operator);
        subscriptions.update(s);
        cache.remove(companyId);
    }
}
