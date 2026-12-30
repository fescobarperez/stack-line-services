package com.erp_maya.returns.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class CreditNoteDtos {

    private CreditNoteDtos() {}

    /** Cuántas unidades se devuelven de un renglón de la venta. El precio lo pone la venta. */
    @Serdeable
    public record ItemRequest(@NotNull Long saleItemId, @NotNull BigDecimal quantity) {}

    /**
     * Una nota de crédito siempre nace de una venta: de ella salen el cliente,
     * la sucursal, los precios y la tasa de IVA.
     */
    @Serdeable
    public record Request(@NotNull Long saleId,
                          /** anulacion | devolucion | descuento. */
                          @NotBlank String noteType,
                          @NotBlank @Size(max = 200) String reason,
                          /**
                           * Cómo se devuelve: efectivo, tarjeta, transferencia, cheque o
                           * saldo (a la cuenta del cliente). Sin valor, como se vendió.
                           */
                          @Nullable String refundMethod,
                          /** De qué turno sale el dinero; sin valor, el que tenga abierto quien la emite. */
                          @Nullable Long cashRegisterId,
                          /** Solo en devolucion. */
                          @Nullable @Valid List<ItemRequest> items,
                          /** Solo en descuento. */
                          @Nullable BigDecimal amount) {}

    @Serdeable
    public record ItemResponse(Long id, Long productId, String productName, BigDecimal quantity,
                               BigDecimal unitPrice, BigDecimal lineTotal, @Nullable String unit) {}

    @Serdeable
    public record Response(Long id, String docNumber, String noteType, String ticketRef, Long saleId,
                           Long clientId, String clientName, String clientNit, String cashier, String branchName,
                           LocalDate returnDate, String reason, String refundMethod, BigDecimal total,
                           /** issued | cancelled. */
                           String status, String felStatus, String felUuid, String felError,
                           List<ItemResponse> items,
                           /** El documento NCRE emitido. Nulo en las notas anteriores, que no tocaron saldos ni partidas. */
                           @Nullable Long documentId,
                           @Nullable BigDecimal tax,
                           /** Lo que se quitó por descuentos posteriores ya acreditados. */
                           @Nullable BigDecimal adjustment) {}

    /** Una venta que se puede elegir para devolver. */
    @Serdeable
    public record SaleOption(Long saleId, String docNumber, Instant saleDate, @Nullable String clientName,
                             BigDecimal total, boolean credit) {}

    /** Un renglón vendido, con lo que queda por devolver. `net` es lo cobrado por todo el renglón. */
    @Serdeable
    public record ReturnableLine(Long saleItemId, @Nullable Long productId, String name, BigDecimal quantity,
                                 BigDecimal returned, BigDecimal available, BigDecimal net,
                                 /** En qué unidad se vendió: en esa se devuelve. */
                                 @Nullable String unit) {}

    /** Un turno abierto del que puede salir el dinero. */
    @Serdeable
    public record Shift(Long id, String name, @Nullable String cashier, @Nullable String branch,
                        boolean own, BigDecimal expectedCash) {}

    /** Todo lo que hace falta para armar la nota de una venta. */
    @Serdeable
    public record Returnable(Long saleId, String docNumber, String docType, Instant saleDate,
                             @Nullable Long clientId, @Nullable String clientName, @Nullable String clientNit,
                             String branchName, boolean credit, @Nullable String paymentMethod,
                             BigDecimal total, BigDecimal taxRate, BigDecimal credited, BigDecimal remaining,
                             /** Lo que el cliente ya pagó de una venta al crédito y se le puede devolver en dinero. */
                             BigDecimal moneyLimit,
                             List<ReturnableLine> lines, List<Shift> shifts) {}

    /** Reintento/actualización del estado FEL de la nota de crédito. */
    @Serdeable
    public record FelRequest(String felStatus, String felUuid, String felError) {}
}
