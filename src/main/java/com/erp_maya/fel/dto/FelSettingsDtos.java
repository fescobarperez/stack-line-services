package com.erp_maya.fel.dto;

import io.micronaut.serde.annotation.Serdeable;

/** Certificador FEL de la empresa y consulta de receptores. */
public final class FelSettingsDtos {

    private FelSettingsDtos() {}

    /**
     * Lo que se devuelve. Sin la contraseña: `hasPassword` dice si hay una
     * guardada. `issuerNit` es el NIT con el que se autentica ante el
     * certificador (sale de Configuración → Empresa) y `credentialsKeyReady`
     * avisa si el servidor puede guardar credenciales.
     */
    @Serdeable
    public record Response(String provider, String environment, String username,
                           Boolean hasPassword, String issuerNit, Boolean credentialsKeyReady) {}

    /**
     * Lo que se envía. `password` nulo o vacío CONSERVA la guardada; para
     * quitarla está `clearPassword`.
     */
    @Serdeable
    public record Request(String provider, String environment, String username,
                          String password, Boolean clearPassword) {}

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
