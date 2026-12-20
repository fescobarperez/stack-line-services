package com.erp_maya.security.permission;

import java.util.List;

/**
 * Lo que pide una ruta para dejar pasar a un usuario.
 *
 * @param kind  FREE: cualquier usuario de la empresa. DELEGATED: la valida su
 *              propio servicio (Salud). ANY_OF: basta con uno de {@code anyOf}.
 *              UNMAPPED: la ruta no tiene regla en {@link PermissionCatalog}.
 * @param anyOf permisos "clave|acción" aceptados; el primero es el de la
 *              pantalla dueña y es el que se nombra al negar.
 * @param rule  patrón de la regla que decidió (para el registro de negaciones).
 */
public record Requirement(Kind kind, List<String> anyOf, String rule) {

    public enum Kind { FREE, DELEGATED, ANY_OF, UNMAPPED }

    public static final String SIN_REGLA = "(sin regla)";

    public Requirement {
        anyOf = List.copyOf(anyOf);
    }

    static Requirement free(String rule) {
        return new Requirement(Kind.FREE, List.of(), rule);
    }

    static Requirement delegated(String rule) {
        return new Requirement(Kind.DELEGATED, List.of(), rule);
    }

    static Requirement anyOf(String rule, List<String> permisos) {
        if (permisos.isEmpty()) {
            throw new IllegalArgumentException("Una regla ANY_OF necesita al menos un permiso: " + rule);
        }
        return new Requirement(Kind.ANY_OF, permisos, rule);
    }

    static Requirement unmapped() {
        return new Requirement(Kind.UNMAPPED, List.of(), SIN_REGLA);
    }

    /** true si hay que mirar los permisos del usuario. */
    public boolean checked() {
        return kind == Kind.ANY_OF || kind == Kind.UNMAPPED;
    }
}
