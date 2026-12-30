package com.erp_maya.fel.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;

public final class FelDtos {

    private FelDtos() {}

    /** Certifica el DTE de una venta. */
    @Serdeable
    public record CertifyRequest(@NotNull Long saleId, String dteType, String series) {}

    /** Reenvía un DTE por certificar; con receptor, corregido. */
    @Serdeable
    public record RetryRequest(@Nullable @Size(max = 20) String receptorNit, @Nullable @Size(max = 200) String receptorName) {}

    /**
     * @param status       autorizado · pendiente · rechazado · anulado · descartado
     * @param annulmentXml si se puede descargar el documento con que se anuló
     * @param mode         contra qué se certificó: simulado · pruebas · produccion
     * @param lastError    por qué no se ha certificado
     */
    @Serdeable
    public record Response(Long id, Long saleId, String dteType, String series, String number,
                           String uuid, String authorizationNumber, String receptorName, String receptorNit,
                           BigDecimal taxableAmount, BigDecimal exemptAmount, BigDecimal tax, BigDecimal total,
                           String status, Instant issuedAt, Instant certifiedAt,
                           Instant annulledAt, String annulReason, boolean annulmentXml,
                           String mode, @Nullable String lastError, int attempts) {}
}
