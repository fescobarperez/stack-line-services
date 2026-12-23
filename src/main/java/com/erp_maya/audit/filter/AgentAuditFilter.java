package com.erp_maya.audit.filter;

import com.erp_maya.audit.service.AgentAuditStore;
import com.erp_maya.platform.security.PlatformAccess;
import com.erp_maya.security.permission.PermissionCatalog;
import com.erp_maya.security.permission.PermissionFilter;
import com.erp_maya.security.permission.Requirement;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MutableHttpResponse;
import io.micronaut.http.annotation.ResponseFilter;
import io.micronaut.http.annotation.ServerFilter;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.authentication.Authentication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.RecordComponent;
import java.net.InetSocketAddress;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Anota en la bitácora cada escritura que TINO hace en el ERP.
 *
 * TINO llama con el token de la persona (o con el del asistente, con los
 * clientes) y manda la cabecera X-Agent-Service: así la bitácora dice «hecho
 * por Ana vía TINO» y en qué conversación, en vez de algo indistinguible de lo
 * que Ana hizo a mano.
 *
 * Solo escrituras que salieron bien (2xx). Las consultas por POST (preview,
 * calculate, evaluate) y las rutas de infraestructura (sesión, el turno de
 * TINO, la propia bitácora) no se anotan. Si la anotación falla, la respuesta
 * sale igual: la operación ya ocurrió.
 */
@ServerFilter("/api/**")
public class AgentAuditFilter {

    private static final Logger log = LoggerFactory.getLogger(AgentAuditFilter.class);

    static final String CABECERA_CONVERSACION = "X-Conversation-Id";
    /** La pone TINO en las escrituras que hace con una herramienta declarada. */
    static final String CABECERA_HERRAMIENTA = "X-Agent-Tool";
    /** La pone TINO cuando registra algo que un superior autorizó (motor de autorizaciones). */
    static final String CABECERA_AUTORIZACION = "X-Agent-Authorization";

    private static final Set<String> ESCRITURAS = Set.of("POST", "PUT", "PATCH", "DELETE");
    private static final Set<String> CONSULTAS = Set.of("preview", "calculate", "evaluate");
    /** Infraestructura, no operaciones del negocio. */
    private static final List<String> FUERA = List.of(
            "/api/auth", "/api/internal", "/api/platform", "/api/agent", "/api/audit-log",
            "/api/notifications", "/api/nav", "/api/search");
    /** El motor de autorizaciones (/api/authorizations). */
    private static final String AUTORIZACIONES = "authorizations";
    /** Lo que identifica al documento en la respuesta, en orden de preferencia. */
    private static final List<String> REFERENCIAS = List.of("docNumber", "receiptNumber", "number", "code");

    private final AgentAuditStore store;

    public AgentAuditFilter(AgentAuditStore store) {
        this.store = store;
    }

    @ResponseFilter
    @ExecuteOn(TaskExecutors.BLOCKING)
    public void filterResponse(HttpRequest<?> request, MutableHttpResponse<?> response) {
        Authentication auth = request.getUserPrincipal(Authentication.class).orElse(null);
        if (auth == null) return;
        AgentAuditStore.Entry e = entrada(
                request.getMethodName(), request.getPath(), response.code(), auth.getAttributes(),
                PlatformAccess.kind(auth),
                request.getHeaders().contains(PermissionFilter.CABECERA_AGENTE),
                request.getHeaders().get(CABECERA_CONVERSACION),
                request.getHeaders().get(CABECERA_HERRAMIENTA),
                request.getHeaders().get(CABECERA_AUTORIZACION),
                response.getBody().orElse(null),
                ip(request));
        if (e == null) return;
        try {
            store.record(e);
        } catch (RuntimeException ex) {
            log.warn("no se pudo anotar en la bitácora {} {} vía TINO: {}", request.getMethodName(), request.getPath(), ex.getMessage());
        }
    }

    static @Nullable AgentAuditStore.Entry entrada(String metodo, String path, int status, Map<String, Object> attrs,
                                                   @Nullable String kind, boolean cabeceraAgente,
                                                   @Nullable String conversacion, @Nullable String herramienta,
                                                   @Nullable Object cuerpo, @Nullable String ip) {
        return entrada(metodo, path, status, attrs, kind, cabeceraAgente, conversacion, herramienta, null, cuerpo, ip);
    }

    /** Lo que se anota de esta respuesta, o null si no es una escritura de TINO. */
    static @Nullable AgentAuditStore.Entry entrada(String metodo, String path, int status, Map<String, Object> attrs,
                                                   @Nullable String kind, boolean cabeceraAgente,
                                                   @Nullable String conversacion, @Nullable String herramienta,
                                                   @Nullable String autorizacion,
                                                   @Nullable Object cuerpo, @Nullable String ip) {
        String m = metodo == null ? "" : metodo.toUpperCase();
        if (!ESCRITURAS.contains(m) || status < 200 || status >= 300) return null;
        boolean viaAgente = cabeceraAgente || PermissionFilter.KIND_SERVICIO.equals(kind)
                || PermissionFilter.KIND_PERSONAL_WHATSAPP.equals(kind);
        if (!viaAgente || PlatformAccess.KIND_PLATFORM.equals(kind)) return null;
        String ruta = path == null ? "" : path;
        if (FUERA.stream().anyMatch(p -> ruta.equals(p) || ruta.startsWith(p + "/"))) return null;
        String[] segs = Arrays.stream(ruta.split("[/?]")).filter(s -> !s.isEmpty()).toArray(String[]::new);
        if (Arrays.stream(segs).anyMatch(CONSULTAS::contains)) return null;
        Long companyId = largo(attrs.get("companyId"));
        if (companyId == null) return null;

        String modulo;
        String accion;
        Requirement r = PermissionCatalog.requirementFor(m, ruta);
        if (r.kind() == Requirement.Kind.ANY_OF) {
            String[] partes = r.anyOf().get(0).split("\\|", 2);
            modulo = partes[0];
            accion = partes.length > 1 ? partes[1] : accionDe(m);
        } else {
            modulo = segs.length > 1 ? segs[1] : "api";
            accion = accionDe(m);
        }
        if (accion.equals("ver")) return null;

        String hecho;
        if (modulo.equals(AUTORIZACIONES)) {
            // No es una pantalla con permisos: TINO solo pide o retira la solicitud.
            boolean retira = segs[segs.length - 1].equals("cancel");
            accion = retira ? "retirar" : "solicitar";
            hecho = retira ? "Retiró una solicitud de autorización" : "Pidió una autorización";
        } else {
            hecho = verbo(accion) + " en " + PermissionCatalog.KEYS.getOrDefault(modulo, modulo);
        }
        String descripcion = hecho + " vía TINO (" + m + " " + recortar(ruta, 200) + ")";
        Long solicitud = largo(autorizacion == null ? null : autorizacion.trim());
        if (solicitud != null) descripcion += " · autorizada en la solicitud #" + solicitud;
        String conv = conversacion == null || conversacion.isBlank() || conversacion.equals("0") ? null : conversacion.trim();
        return new AgentAuditStore.Entry(companyId, largo(attrs.get("userId")), modulo, accion,
                m.equals("DELETE") ? "warning" : "info", descripcion, referencia(cuerpo), ip, conv,
                herramienta == null || herramienta.isBlank() ? null : herramienta.trim());
    }

    private static String accionDe(String metodo) {
        return switch (metodo) {
            case "POST" -> "crear";
            case "DELETE" -> "eliminar";
            default -> "editar";
        };
    }

    private static String verbo(String accion) {
        return switch (accion) {
            case "crear" -> "Creó";
            case "eliminar" -> "Eliminó";
            case "editar" -> "Modificó";
            default -> accion;
        };
    }

    /** El número del documento (o su id) en lo que respondió el controlador. */
    static @Nullable String referencia(@Nullable Object cuerpo) {
        Object o = cuerpo instanceof Collection<?> c ? c.stream().findFirst().orElse(null) : cuerpo;
        if (o == null) return null;
        try {
            if (o instanceof Map<?, ?> mapa) {
                for (String k : REFERENCIAS) {
                    Object v = mapa.get(k);
                    if (v != null && !v.toString().isBlank()) return v.toString();
                }
                Object id = mapa.get("id");
                return id == null ? null : "#" + id;
            }
            if (!o.getClass().isRecord()) return null;
            RecordComponent[] comps = o.getClass().getRecordComponents();
            for (String k : REFERENCIAS) {
                Object v = valor(o, comps, k);
                if (v != null && !v.toString().isBlank()) return v.toString();
            }
            Object id = valor(o, comps, "id");
            return id == null ? null : "#" + id;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    private static @Nullable Object valor(Object o, RecordComponent[] comps, String nombre)
            throws ReflectiveOperationException {
        for (RecordComponent c : comps) {
            if (c.getName().equals(nombre)) return c.getAccessor().invoke(o);
        }
        return null;
    }

    private static @Nullable String ip(HttpRequest<?> request) {
        try {
            InetSocketAddress a = request.getRemoteAddress();
            return a == null ? null : a.getHostString();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String recortar(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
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
