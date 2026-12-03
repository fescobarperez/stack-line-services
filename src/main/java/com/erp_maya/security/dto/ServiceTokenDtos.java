package com.erp_maya.security.dto;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Token de servicio que el ERP emite a agents-services, uno por empresa. */
public final class ServiceTokenDtos {

    private ServiceTokenDtos() {}

    @Serdeable
    public record Request(@NotNull Long companyId) {}

    @Serdeable
    public record Response(String token, int expiresIn) {}

    /** Quien escribe por el WhatsApp de la empresa: su número (wa_id). */
    @Serdeable
    public record StaffRequest(@NotNull Long companyId, @NotBlank String phone) {}

    /** Token corto del usuario reconocido, con sus permisos. */
    @Serdeable
    public record StaffResponse(String token, int expiresIn, Long userId, String name, String roleName) {}
}
