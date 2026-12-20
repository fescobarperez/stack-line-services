package com.erp_maya.security.permission;

import java.util.Set;

/**
 * Decide si un usuario puede llamar una ruta, sin estado ni base de datos:
 * el filtro le agrega el modo (auditar o aplicar) y el registro.
 */
public final class PermissionGuard {

    private PermissionGuard() {}

    public record Decision(boolean allowed, Requirement requirement) {}

    public static Decision decide(String method, String path, Set<String> perms) {
        Requirement r = PermissionCatalog.requirementFor(method, path);
        boolean ok = switch (r.kind()) {
            case FREE, DELEGATED -> true;
            case ANY_OF -> RolePermissions.allows(perms, r.anyOf());
            // El administrador lo puede todo; para el resto, sin regla no se adivina.
            case UNMAPPED -> perms.contains(RolePermissions.ALL);
        };
        return new Decision(ok, r);
    }

    /** Lo que se le dice a la persona (y a TINO, que lo repite) cuando se niega. */
    public static String message(Requirement r) {
        if (r.kind() != Requirement.Kind.ANY_OF) {
            return "Esta operación todavía no tiene un permiso asignado. Avísale a Stackline.";
        }
        String p = r.anyOf().get(0);
        int i = p.indexOf('|');
        String clave = p.substring(0, i);
        String pantalla = PermissionCatalog.KEYS.getOrDefault(clave, clave);
        String verbo = switch (p.substring(i + 1)) {
            case "ver" -> "ver";
            case "crear" -> "crear";
            case "editar" -> "modificar";
            default -> "eliminar o anular";
        };
        return "No tienes permiso para " + verbo + " en " + pantalla
                + ". Pídeselo al administrador de tu empresa.";
    }
}
