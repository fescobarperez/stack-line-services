package com.erp_maya.receivable.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class PaymentDtos {

    private PaymentDtos() {}

    @Serdeable
    /**
     * `bankAccountId` es obligatorio en transferencia y depósito; en los demás sobra.
     * `cashAccountId` es opcional: la cuenta de caja concreta a la que entra un
     * cobro en efectivo o cheque. Si no viene, se usa la de la plantilla de
     * Partidas automáticas.
     * `bankAmount` es lo que entró al banco en la moneda de esa cuenta: obligatorio
     * si no es la de la empresa. `amount` siempre va en la de la empresa.
     */
    public record Request(@NotNull Long clientId, Long saleId, Long projectId, @NotNull BigDecimal amount,
                          LocalDate paymentDate, String method, String reference, String notes,
                          Long bankAccountId, Long cashAccountId, Long quoteId,
                          @Nullable BigDecimal bankAmount) {}

    /**
     * Las cuentas para registrar un cobro, sin sus saldos: quien cobra desde
     * Clientes no tiene por qué ver Bancos ni Contabilidad.
     */
    @Serdeable
    public record Destinations(List<Destination> banks, List<Destination> cash) {}

    /**
     * `code` es el código contable; nulo en las de banco. `currency` solo viene en un
     * banco que usa otra moneda que la empresa: ahí hay que decir cuánto se movió.
     */
    @Serdeable
    public record Destination(Long id, @Nullable String code, String name, @Nullable String currency) {}

    @Serdeable
    public record Response(Long id, Long clientId, String clientName, Long saleId, Long projectId,
                           BigDecimal amount,
                           LocalDate paymentDate, String method, String reference, String notes,
                           String receiptNumber, Instant receiptPrintedAt,
                           Long bankAccountId, Long bankMovementId, Long quoteId) {}
}
