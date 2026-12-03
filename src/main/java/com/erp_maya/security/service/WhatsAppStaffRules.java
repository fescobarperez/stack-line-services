package com.erp_maya.security.service;

import io.micronaut.core.annotation.Nullable;

import java.util.List;

/**
 * Reglas del personal por WhatsApp (fase 4b de insumos), sin base de datos.
 *
 * El teléfono se guarda solo con dígitos y se reconoce como los clientes por
 * WhatsApp: por sus últimos 8 dígitos (el número sin código de país). Así
 * «5555-1234», «+502 5555 1234» y el wa_id «50255551234» son el mismo.
 */
public final class WhatsAppStaffRules {

    private WhatsAppStaffRules() {}

    /** Dígitos con los que se compara (igual que ClientService.findByPhone). */
    public static final int DIGITOS = 8;
    static final int MAX_DIGITOS = 15;

    /** El teléfono solo con dígitos; nulo si viene vacío. Entre 8 y 15 dígitos. */
    public static @Nullable String normalizar(@Nullable String phone) {
        if (phone == null || phone.isBlank()) return null;
        String d = phone.replaceAll("[^0-9]", "");
        if (d.length() < DIGITOS || d.length() > MAX_DIGITOS) {
            throw new IllegalStateException("El teléfono debe tener entre " + DIGITOS + " y " + MAX_DIGITOS
                    + " dígitos (con o sin código de país).");
        }
        return d;
    }

    /** Los últimos 8 dígitos, o nulo si no alcanza. */
    public static @Nullable String ultimos(@Nullable String phone) {
        if (phone == null) return null;
        String d = phone.replaceAll("[^0-9]", "");
        return d.length() < DIGITOS ? null : d.substring(d.length() - DIGITOS);
    }

    /** Si una lista de permisos de rol incluye `clave` («modulo|accion») o todo («*»). */
    public static boolean tienePermiso(@Nullable List<String> permisos, String clave) {
        if (permisos == null) return false;
        return permisos.contains("*") || permisos.contains(clave);
    }
}
