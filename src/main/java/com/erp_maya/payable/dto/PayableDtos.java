package com.erp_maya.payable.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class PayableDtos {

    private PayableDtos() {}

    /**
     * @param taxAmount        el IVA que trae la factura; nulo o cero si no lo desglosa
     * @param expenseAccountId la cuenta contable de lo que no entra a bodega; nula, la de la plantilla
     * @param closesOrder      no vendrá otra factura de esta orden: la diferencia contra
     *                         el precio pedido se salda en vez de quedar pendiente
     */
    @Serdeable
    public record InvoiceRequest(String docNumber, @NotNull Long supplierId, Long purchaseOrderId,
                                 Long projectId,
                                 LocalDate invoiceDate, LocalDate dueDate, @NotNull BigDecimal amount,
                                 @Nullable BigDecimal taxAmount, @Nullable Long expenseAccountId,
                                 @Nullable Boolean closesOrder) {}

    /** Lo que necesita la captura de una factura: órdenes por facturar, cuentas de gasto e IVA. */
    @Serdeable
    public record InvoiceForm(BigDecimal taxRate, boolean recoversTax, List<PendingOrder> orders,
                              List<ExpenseAccount> expenseAccounts) {}

    /** Una orden con mercadería por facturar. `pending` es sin el IVA que se recupera. */
    @Serdeable
    public record PendingOrder(Long id, String docNumber, Long supplierId, String supplierName, Long projectId,
                               LocalDate orderDate, BigDecimal pending) {}

    @Serdeable
    public record ExpenseAccount(Long id, String code, String name) {}

    /** @param purchaseOrderNumber el número con que se conoce la orden, no su id */
    @Serdeable
    public record InvoiceResponse(Long id, String docNumber, Long supplierId, String supplierName,
                                  Long purchaseOrderId, Long projectId, LocalDate invoiceDate, LocalDate dueDate,
                                  BigDecimal amount, BigDecimal paidAmount, String status,
                                  @Nullable BigDecimal taxAmount, @Nullable String purchaseOrderNumber) {}

    /**
     * @param bankAccountId la cuenta bancaria de la que sale el dinero (transferencia, depósito, cheque, tarjeta)
     * @param cashAccountId la cuenta contable de la caja, si es en efectivo; nula, la de la plantilla
     * @param bankAmount    lo que salió del banco en la moneda de esa cuenta; obligatorio si no es la de la empresa
     */
    @Serdeable
    public record PaymentRequest(@NotNull Long supplierId, Long purchaseInvoiceId, @NotNull BigDecimal amount,
                                 LocalDate paymentDate, String method, String reference, String notes,
                                 @Nullable Long bankAccountId, @Nullable Long cashAccountId,
                                 @Nullable BigDecimal bankAmount) {}

    @Serdeable
    public record PaymentResponse(Long id, Long supplierId, String supplierName, Long purchaseInvoiceId,
                                  BigDecimal amount, LocalDate paymentDate, String method,
                                  String reference, String notes, @Nullable Long bankAccountId) {}
}
