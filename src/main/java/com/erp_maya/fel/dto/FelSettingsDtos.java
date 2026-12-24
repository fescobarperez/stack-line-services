package com.erp_maya.fel.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

/** Certificador FEL de la empresa y consulta de receptores. */
public final class FelSettingsDtos {

    private FelSettingsDtos() {}

    /**
     * Lo que ve la empresa. `provider`: código del certificador, o «simulado»
     * si no tiene (y entonces sin nombre ni ambiente). Las credenciales solo se
     * manejan en la consola.
     */
    @Serdeable
    public record Response(String provider, @Nullable String providerName, @Nullable String environment) {}

    /** Resultado de la prueba de conexión: nunca lanza, siempre informa. */
    @Serdeable
    public record TestResult(Boolean ok, String message) {}

    /**
     * Resultado de consultar un NIT. Siempre 200: no encontrarlo o no tener
     * certificador son resultados de la consulta, no errores de la petición.
     *
     * estado: ENCONTRADO · NO_ENCONTRADO · NIT_INVALIDO · NO_CONFIGURADO · ERROR
     */
    @Serdeable
    public record Receptor(String estado, String nit, String nombre, String mensaje) {}
}
