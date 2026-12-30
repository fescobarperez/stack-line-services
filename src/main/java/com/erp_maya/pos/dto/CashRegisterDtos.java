package com.erp_maya.pos.dto;

import com.erp_maya.pos.domain.CashCount;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public final class CashRegisterDtos {

    private CashRegisterDtos() {}

    @Serdeable
    public record OpenRequest(@NotNull Long cashPointId, Long userId, BigDecimal openingAmount) {}

    /** @param cashCount los billetes y monedas contados; vacío si solo se escribió el total */
    @Serdeable
    public record CloseRequest(@NotNull BigDecimal closingAmount, @Nullable List<CashCount> cashCount) {}

    @Serdeable
    public record Response(Long id, Long branchId, String branchName,
                           Long cashPointId, String cashPointCode, String cashPointName,
                           java.time.LocalDate businessDate, Long userId, String userName,
                           Instant openedAt, Instant closedAt, BigDecimal openingAmount, BigDecimal closingAmount,
                           BigDecimal salesTotal, BigDecimal salesCash, BigDecimal salesCard, BigDecimal refunds,
                           BigDecimal difference, String status,
                           /** Vendido al crédito: un dato aparte, no está en salesTotal ni en el efectivo esperado. */
                           BigDecimal salesCredit,
                           /** Con qué billetes y monedas se cerró, si se contó así. */
                           @Nullable List<CashCount> cashCount) {}

    /** Una venta del turno, lo justo para listarla en el detalle. */
    @Serdeable
    public record ShiftSale(Long id, String docNumber, Instant createdAt,
                            String paymentMethod, BigDecimal total, String status) {}

    /**
     * Detalle de un turno para el panel lateral.
     *
     * `otherTotal` existe porque salesCash y salesCard no suman salesTotal: una
     * venta por transferencia, cheque o depósito entra al total y a ninguno de
     * los dos. Sin ese renglón las cifras no cuadran a la vista.
     *
     * `expectedCash` es lo que debería haber en la gaveta al cerrar: fondo de
     * apertura más efectivo vendido menos devoluciones.
     */
    @Serdeable
    public record ShiftDetail(Response register, long ticketCount,
                              BigDecimal otherTotal, BigDecimal expectedCash,
                              BigDecimal averageTicket, List<ShiftSale> lastSales) {}
}
