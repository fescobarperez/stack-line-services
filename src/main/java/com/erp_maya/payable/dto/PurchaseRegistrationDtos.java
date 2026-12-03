package com.erp_maya.payable.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Registrar una compra a partir de una factura de proveedor (la que el
 * asistente leyó de una foto y el usuario revisó): proveedor, renglones con
 * su producto, impuestos y total.
 *
 * El mismo cuerpo sirve para la vista previa y para el registro: lo que se
 * registra es exactamente lo que se previsualizó.
 */
public final class PurchaseRegistrationDtos {

    private PurchaseRegistrationDtos() {
    }

    /** Proveedor existente (id) o uno nuevo con su nombre y NIT; si el NIT ya existe, se usa ese. */
    @Serdeable
    public record SupplierRef(@Nullable Long id, @Nullable @Size(max = 200) String name,
                              @Nullable @Size(max = 30) String nit) {
    }

    /** Producto que se crea con el registro. */
    @Serdeable
    public record NewProduct(@NotBlank @Size(max = 200) String name, @Nullable @Size(max = 30) String unit,
                             @Nullable Long categoryId) {
    }

    /**
     * Un renglón de la factura. Va con un producto existente, con uno nuevo
     * o se omite (`skip`, p. ej. un flete): lo omitido cuenta en el total por
     * pagar pero no entra a bodega.
     *
     * Precios tal como vienen impresos en la factura.
     */
    @Serdeable
    public record Line(@Nullable Long productId, @Nullable @Valid NewProduct newProduct, @Nullable Boolean skip,
                       @Nullable @Size(max = 300) String description, @Nullable @Size(max = 60) String supplierCode,
                       @NotNull BigDecimal quantity, @Nullable BigDecimal unitPrice, @Nullable BigDecimal discount,
                       @Nullable BigDecimal lineTotal, @Nullable @Size(max = 40) String lot, @Nullable LocalDate expiry) {
    }

    /** Un impuesto que trae la factura (IVA, IDP, timbre…). */
    @Serdeable
    public record Tax(@NotBlank @Size(max = 20) String code, @Nullable @Size(max = 80) String name,
                      @Nullable BigDecimal rate, @Nullable BigDecimal base, @NotNull BigDecimal amount) {
    }

    @Serdeable
    public record Request(@NotNull @Valid SupplierRef supplier,
                          @Nullable @Size(max = 60) String docNumber,
                          @Nullable @Size(max = 80) String felAuthorization,
                          @Nullable LocalDate invoiceDate,
                          @Nullable LocalDate dueDate,
                          @Nullable Long branchId,
                          /** Los precios de los renglones ya incluyen el IVA. Nulo = se deduce del total. */
                          @Nullable Boolean pricesIncludeTax,
                          @NotEmpty @Valid List<Line> lines,
                          @Nullable @Valid List<Tax> taxes,
                          /** Total impreso en la factura; nulo = la suma de los renglones. */
                          @Nullable BigDecimal total,
                          @Nullable Long attachmentId,
                          @Nullable @Size(max = 500) String notes) {
    }

    // ── Vista previa ──────────────────────────────────────────────────────

    /** status: existing · new · missing. */
    @Serdeable
    public record SupplierView(@Nullable Long id, @Nullable String name, @Nullable String nit, String status,
                               @Nullable String paymentTerms) {
    }

    /**
     * action: existing · new · skip · missing (falta decidir el producto).
     * unitCost: costo por unidad de compra con que entra a bodega.
     */
    @Serdeable
    public record LineView(int index, @Nullable Long productId, @Nullable String productName, @Nullable String productSku,
                           @Nullable String unit, String action, @Nullable String description,
                           @Nullable String supplierCode, BigDecimal quantity, BigDecimal unitPrice,
                           @Nullable BigDecimal discount, BigDecimal lineTotal, @Nullable BigDecimal unitCost,
                           String lotControl, @Nullable String lot, @Nullable LocalDate expiry, List<String> problems) {
    }

    @Serdeable
    public record TaxView(String code, @Nullable String name, @Nullable BigDecimal rate, @Nullable BigDecimal base,
                          BigDecimal amount, boolean recoverable) {
    }

    @Serdeable
    public record BranchView(Long id, String name) {
    }

    /**
     * ready: se puede registrar tal cual (no hay `errors`). Los `warnings`
     * no impiden registrar: piden revisar.
     */
    @Serdeable
    public record Preview(SupplierView supplier, @Nullable String docNumber, @Nullable String felAuthorization,
                          LocalDate invoiceDate, LocalDate dueDate, @Nullable BranchView branch,
                          List<BranchView> branches, boolean pricesIncludeTax, boolean costIncludesTax,
                          List<LineView> lines, List<TaxView> taxes, BigDecimal linesTotal, BigDecimal subtotal,
                          BigDecimal taxTotal, BigDecimal total, BigDecimal inventoryCost,
                          @Nullable Long duplicateInvoiceId, @Nullable Long attachmentId,
                          List<String> errors, List<String> warnings, boolean ready) {
    }

    @Serdeable
    public record Registered(Long invoiceId, String docNumber, Long supplierId, String supplierName,
                             boolean supplierCreated, @Nullable Long purchaseOrderId,
                             @Nullable String purchaseOrderNumber, List<Long> createdProductIds, int receivedLines,
                             BigDecimal subtotal, BigDecimal taxTotal, BigDecimal total) {
    }
}
