package com.erp_maya.security.controller;

import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.security.permission.PermissionCatalog;
import com.erp_maya.security.permission.PermissionModeService;
import com.erp_maya.security.permission.RolePermissions;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Lo que puede hacer quien llama: sus permisos (ya expandidos al formato
 * actual), los módulos del plan de su empresa y el modo en que el backend
 * aplica los permisos.
 *
 * Lo pide TINO al empezar cada turno con el token con el que va a operar (el
 * del usuario o el del asistente), para no ofrecerle al modelo herramientas
 * que el ERP le negaría.
 */
@Controller("/api/auth/capabilities")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class CapabilitiesController {

    /**
     * @param kind              user, whatsapp_staff o service (el token del asistente, con los permisos
     *                          de su rol «Asistente TINO»).
     * @param permissionsMode   audit: el backend solo anota lo que el rol no permite; enforce: lo niega.
     */
    @Serdeable
    public record Capabilities(@Nullable Long userId, @Nullable String name, @Nullable Long companyId,
                               @Nullable String companyName, @Nullable Long roleId, @Nullable String roleName,
                               @Nullable Integer authLevelRank, String kind, boolean allPermissions,
                               List<String> permissions, List<String> modules, String permissionsMode) {}

    private final SubscriptionService subscriptions;
    private final PermissionModeService modes;

    public CapabilitiesController(SubscriptionService subscriptions, PermissionModeService modes) {
        this.subscriptions = subscriptions;
        this.modes = modes;
    }

    @Get
    public Capabilities get(Authentication auth) {
        Map<String, Object> a = auth.getAttributes();
        Long companyId = largo(a.get("companyId"));
        Set<String> perms = RolePermissions.of(auth);
        Long rank = largo(a.get("authLevelRank"));
        Object kind = a.get("kind");
        return new Capabilities(
                largo(a.get("userId")), texto(a.get("name")), companyId, texto(a.get("companyName")),
                largo(a.get("roleId")), texto(a.get("roleName")), rank == null ? null : rank.intValue(),
                kind == null ? "user" : kind.toString(),
                perms.contains(RolePermissions.ALL),
                lista(perms),
                companyId == null ? List.of() : subscriptions.modules(companyId),
                companyId == null ? modes.defaultMode().code() : modes.mode(companyId).code());
    }

    /** Con "*" se listan todos, para que quien lo lea no tenga que conocer el comodín. */
    static List<String> lista(Set<String> perms) {
        if (perms.contains(RolePermissions.ALL)) {
            return PermissionCatalog.KEYS.keySet().stream().sorted()
                    .flatMap(k -> PermissionCatalog.ACTIONS.stream().map(a -> k + "|" + a)).toList();
        }
        return perms.stream().sorted().toList();
    }

    private static @Nullable String texto(@Nullable Object o) {
        return o == null ? null : o.toString();
    }

    private static @Nullable Long largo(@Nullable Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(o.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
