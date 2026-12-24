package com.erp_maya.platform.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;

/**
 * Certificadores FEL y el que usa cada empresa (API.md · «Certificadores FEL»).
 * La contraseña entra pero nunca sale: {@code hasPassword} dice si hay una guardada.
 */
public final class PlatformFelDtos {

    private PlatformFelDtos() {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CertifierView(Long id, String code, String name, String testUrl, String prodUrl,
                                boolean active, long companiesCount) {}

    /** {@code certifierCodes}: los que el ERP sabe llamar. {@code credentialsKeyReady}: si puede guardar contraseñas. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CatalogView(List<CertifierView> certifiers, List<String> certifierCodes,
                              boolean credentialsKeyReady) {}

    @Serdeable
    public record CertifierIn(@Nullable String code, @Nullable String name, @Nullable String testUrl,
                              @Nullable String prodUrl, @Nullable Boolean active) {}

    @Serdeable
    public record CertifierRef(Long id, String code, String name) {}

    /** {@code certifier} null = sin certificador (modo simulado). {@code issuerNit}: con el que se autentica; sin uno válido no puede. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CompanyFelView(Long companyId, String companyName, String companyCode, String companyStatus,
                                 boolean moduleEnabled, @Nullable CertifierRef certifier,
                                 @Nullable String environment, @Nullable String username, boolean hasPassword,
                                 @Nullable String issuerNit, boolean issuerNitValid,
                                 @Nullable String updatedBy, @Nullable Instant updatedAt) {}

    /** {@code certifierId} null lo quita. {@code password} vacía conserva la guardada. */
    @Serdeable
    public record CompanyFelIn(@Nullable Long certifierId, @Nullable String environment,
                               @Nullable String username, @Nullable String password) {}
}
