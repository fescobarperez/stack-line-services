package com.erp_maya.security.permission;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.security.authentication.Authentication;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Los permisos de un usuario en el formato actual ("clave|acción").
 *
 * Los roles guardados pueden traer formatos viejos que el front todavía
 * entiende (permsToMatrix en maya-ui/src/lib/permissions.js): grupos como
 * "Inventario|ver", ids renombrados ("catalog|ver") y los códigos cortos del
 * mock original ("pos", "inv:r"). Se expanden igual aquí; si no, un rol que
 * en pantalla funciona quedaría negado en el backend.
 */
public final class RolePermissions {

    private RolePermissions() {}

    /** Todos los permisos (el administrador). */
    public static final String ALL = "*";

    private static final Map<String, String> RENOMBRADOS = Map.of("catalog", "rawmaterials");

    private static final Map<String, List<String>> GRUPOS_ANTIGUOS = Map.ofEntries(
            Map.entry("Punto de venta", List.of("pos", "promotions")),
            Map.entry("Facturación", List.of("billing", "fel", "returns")),
            Map.entry("Cierre de caja", List.of("cash")),
            Map.entry("Inventario", List.of("inventory", "rawmaterials", "variants", "stockcount", "uom", "transfers")),
            Map.entry("Compras", List.of("purchases", "cxp")),
            Map.entry("Reportes", List.of("reports", "quotes")),
            Map.entry("Clientes", List.of("clients", "loyalty", "cxc")),
            Map.entry("Contabilidad", List.of("accounting", "postingtemplates", "costcenters", "presupuestos",
                    "ledger", "financials", "banks", "bankrec")),
            Map.entry("Mantenimientos", List.of("maintenance", "users", "payroll", "fixedassets", "audit")),
            Map.entry("Configuración", List.of("config")));

    private static final Map<String, List<String>> CODIGOS_CORTOS = Map.of(
            "pos", List.of("pos|ver", "pos|crear"),
            "pos:r", List.of("pos|ver"),
            "inv", List.of("inventory|ver", "inventory|crear", "inventory|editar"),
            "inv:r", List.of("inventory|ver"),
            "rpt", List.of("reports|ver"),
            "rpt:com", List.of("reports|ver", "purchases|ver"),
            "tkt", List.of("billing|ver", "billing|crear"),
            "tkt:r", List.of("billing|ver"));

    /** Permisos del token: atributo {@code permissions} más los roles, expandidos. */
    public static Set<String> of(@Nullable Authentication auth) {
        if (auth == null) return Set.of();
        Set<String> crudos = new TreeSet<>(auth.getRoles());
        Object attr = auth.getAttributes().get("permissions");
        if (attr instanceof Collection<?> c) {
            c.forEach(p -> { if (p != null) crudos.add(p.toString()); });
        }
        return expand(crudos);
    }

    /** Lleva cada permiso guardado al formato actual. Lo que no reconoce lo descarta. */
    public static Set<String> expand(Collection<String> crudos) {
        Set<String> out = new TreeSet<>();
        for (String p : crudos) {
            if (p == null) continue;
            if (p.equals(ALL)) {
                out.add(ALL);
                continue;
            }
            int i = p.indexOf('|');
            if (i < 0) {
                out.addAll(CODIGOS_CORTOS.getOrDefault(p, List.of()));
                continue;
            }
            String clave = p.substring(0, i);
            String accion = p.substring(i + 1);
            if (!PermissionCatalog.ACTIONS.contains(accion)) continue;
            List<String> grupo = GRUPOS_ANTIGUOS.get(clave);
            if (grupo != null) {
                grupo.forEach(id -> out.add(id + "|" + accion));
            } else {
                out.add(RENOMBRADOS.getOrDefault(clave, clave) + "|" + accion);
            }
        }
        return out;
    }

    /** true si tiene todos los permisos o al menos uno de los aceptados. */
    public static boolean allows(Set<String> perms, Collection<String> anyOf) {
        return perms.contains(ALL) || anyOf.stream().anyMatch(perms::contains);
    }
}
