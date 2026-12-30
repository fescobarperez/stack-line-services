package com.erp_maya.platform.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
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

    /**
     * El emisor de las facturas. {@code isrPhrase}: 1 pagos trimestrales, 2 retención definitiva.
     * {@code finalConsumerMax}: desde ese total se exige NIT o DPI; null = sin tope.
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Issuer(@Nullable String name, @Nullable Integer isrPhrase, @Nullable Boolean ivaWithholder,
                         @Nullable Integer establishmentCode, @Nullable String establishmentName,
                         @Nullable String address, @Nullable String postalCode, @Nullable String municipality,
                         @Nullable String department, @Nullable BigDecimal finalConsumerMax) {}

    /**
     * {@code certifier} null = sin certificador (modo simulado). {@code issuerNit}: con el que se autentica; sin uno
     * válido no puede. {@code certify}: si las facturas salen de verdad. {@code pendingDocuments}: las que no han salido.
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CompanyFelView(Long companyId, String companyName, String companyCode, String companyStatus,
                                 boolean moduleEnabled, @Nullable CertifierRef certifier,
                                 @Nullable String environment, @Nullable String username, boolean hasPassword,
                                 @Nullable String issuerNit, boolean issuerNitValid,
                                 boolean certify, @Nullable Issuer issuer, long pendingDocuments,
                                 @Nullable String updatedBy, @Nullable Instant updatedAt) {}

    /** {@code certifierId} null lo quita. {@code password} vacía conserva la guardada; {@code certify} e {@code issuer} ausentes, también. */
    @Serdeable
    public record CompanyFelIn(@Nullable Long certifierId, @Nullable String environment,
                               @Nullable String username, @Nullable String password,
                               @Nullable Boolean certify, @Nullable Issuer issuer) {}
}
