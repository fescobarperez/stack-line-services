package com.erp_maya.security.permission;

import com.erp_maya.platform.security.PlatformAccess;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.core.order.Ordered;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.RequestFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.core.annotation.Order;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.serde.annotation.Serdeable;
import io.micronaut.web.router.RouteAttributes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;

/**
 * Hace cumplir los permisos del rol en la API ({@link PermissionCatalog}).
 *
 * Corre después de ModuleFilter: si la empresa no tiene el módulo, la
 * respuesta es MODULE_NOT_ENABLED, que le dice más a la persona (y a TINO)
 * que «no tienes permiso».
 *
 * En modo AUDIT deja pasar y anota; en ENFORCE responde 403
 * PERMISSION_DENIED con los permisos que habrían bastado.
 *
 * No aplica a la consola de Stackline (PlatformAudienceFilter). Sí al token
 * de servicio del asistente (TINO con clientes), que trae los permisos de su
 * rol «Asistente TINO», y al personal que escribe por WhatsApp, cuyo token es
 * el del usuario.
 */
@ServerFilter("/api/**")
public class PermissionFilter {

    private static final Logger log = LoggerFactory.getLogger(PermissionFilter.class);

    /** La pone agents-services en cada llamada que hace TINO. */
    public static final String CABECERA_AGENTE = "X-Agent-Service";
    public static final String KIND_SERVICIO = "service";
    public static final String KIND_PERSONAL_WHATSAPP = "whatsapp_staff";

    @Serdeable
    public record PermissionError(int status, String error, String message, String code,
                                  List<String> required, String rule) {}

    private final PermissionModeService modes;
    private final PermissionDenialStore denials;

    public PermissionFilter(PermissionModeService modes, PermissionDenialStore denials) {
        this.modes = modes;
        this.denials = denials;
    }

    @RequestFilter
    @Order(Ordered.LOWEST_PRECEDENCE - 3)
    @ExecuteOn(TaskExecutors.BLOCKING)
    @Nullable
    public HttpResponse<PermissionError> filterRequest(HttpRequest<?> request) {
        Authentication auth = request.getUserPrincipal(Authentication.class).orElse(null);
        if (auth == null) {
            return null; // anónimo: lo decide @Secured
        }
        Map<String, Object> attrs = auth.getAttributes();
        String kind = PlatformAccess.kind(auth);
        if (PlatformAccess.KIND_PLATFORM.equals(kind)) {
            return null;
        }
        Long companyId = largo(attrs.get("companyId"));
        if (companyId == null) {
            return null;
        }
        String method = request.getMethodName();
        String path = request.getPath();
        PermissionGuard.Decision d = PermissionGuard.decide(method, path, RolePermissions.of(auth));
        if (d.allowed()) {
            return null;
        }
        Requirement r = d.requirement();
        if (r.kind() == Requirement.Kind.UNMAPPED && !existeRuta(request)) {
            return null; // la ruta no existe: que responda el 404 de siempre, sin anotar nada
        }

        boolean enforce = modes.mode(companyId) == PermissionMode.ENFORCE;
        boolean viaAgent = request.getHeaders().contains(CABECERA_AGENTE)
                || KIND_PERSONAL_WHATSAPP.equals(kind) || KIND_SERVICIO.equals(kind);
        Long userId = largo(attrs.get("userId"));
        log.info("permiso {}: empresa {} usuario {} {} {} pide {}{}", enforce ? "negado" : "faltante (auditoría)",
                companyId, userId, method, path, r.anyOf().isEmpty() ? r.rule() : r.anyOf(),
                viaAgent ? " (vía TINO)" : "");
        try {
            denials.record(companyId, largo(attrs.get("roleId")), userId, method, r, path, viaAgent, enforce);
        } catch (RuntimeException e) {
            // El registro no puede tumbar la operación: en auditoría la llamada debe seguir.
            log.warn("no se pudo anotar la negación de permiso: {}", e.getMessage());
        }
        if (!enforce) {
            return null;
        }
        String code = r.kind() == Requirement.Kind.UNMAPPED ? "PERMISSION_UNMAPPED" : "PERMISSION_DENIED";
        return HttpResponse.<PermissionError>status(HttpStatus.FORBIDDEN).body(new PermissionError(
                403, "Forbidden", PermissionGuard.message(r), code, r.anyOf(), r.rule()));
    }

    /**
     * Los filtros corren después de buscar la ruta: sin ella, Micronaut
     * responderá 404. Toda ruta que sí existe tiene regla (lo revisa
     * PermissionCatalogTest), así que una sin regla y sin ruta es un error de
     * tipeo o un bot, no algo que negar ni anotar.
     */
    protected boolean existeRuta(HttpRequest<?> request) {
        return RouteAttributes.getRouteMatch(request).isPresent();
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
