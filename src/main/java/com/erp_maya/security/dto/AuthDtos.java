package com.erp_maya.security.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

public final class AuthDtos {

    private AuthDtos() {}

    @Serdeable
    public record LoginRequest(@NotBlank String companyCode,
                               @NotBlank String email,
                               @NotBlank String password) {}

    /** Lo que la pantalla de ingreso muestra al escribir el código. `environment` es nulo en producción. */
    @Serdeable
    public record CompanyPreview(String name, @Nullable String environment) {}

    @Serdeable
    public record PasswordResetRequest(@NotBlank String companyCode, @NotBlank String email) {}

    /** `byEmail` falso: la empresa no tiene correo configurado y el enlace lo da un administrador. */
    @Serdeable
    public record PasswordResetResponse(boolean byEmail) {}

    @Serdeable
    /** `enabledModules`: lo que el plan de la empresa incluye; la app oculta el resto. */
    public record LoginResponse(String token, UserInfo user, List<String> enabledModules) {}

    @Serdeable
    /** `authLevel*` es nulo para quien no aprueba nada: la UI oculta lo que no aplica. */
    public record UserInfo(Long id, String name, String email,
                           Long companyId, String companyName,
                           Long roleId, String roleName,
                           Long authLevelId, String authLevelName, Short authLevelRank,
                           List<String> permissions) {}
}
