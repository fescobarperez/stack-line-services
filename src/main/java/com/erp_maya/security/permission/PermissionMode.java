package com.erp_maya.security.permission;

import io.micronaut.core.annotation.Nullable;

import java.util.Locale;

/**
 * Qué hace el backend cuando un usuario no tiene el permiso de una ruta.
 *
 * AUDIT: la deja pasar y la anota en permission_denials. Sirve para ver qué
 * roles quedarían cortos antes de bloquear a nadie.
 * ENFORCE: responde 403 PERMISSION_DENIED (y también la anota).
 */
public enum PermissionMode {
    AUDIT, ENFORCE;

    public String code() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** null o vacío → null. Un valor desconocido es un error de configuración: falla. */
    public static @Nullable PermissionMode parse(@Nullable String s) {
        if (s == null || s.isBlank()) return null;
        return switch (s.trim().toLowerCase(Locale.ROOT)) {
            case "audit", "auditar" -> AUDIT;
            case "enforce", "aplicar" -> ENFORCE;
            default -> throw new IllegalArgumentException(
                    "Modo de permisos desconocido: '" + s + "'. Usa audit o enforce.");
        };
    }
}
