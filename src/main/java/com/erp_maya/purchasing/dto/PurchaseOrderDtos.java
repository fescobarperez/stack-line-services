package com.erp_maya.purchasing.dto;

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

public final class PurchaseOrderDtos {

    private PurchaseOrderDtos() {}

    @Serdeable
    public record ItemRequest(@NotNull Long productId, @NotNull BigDecimal qtyOrdered,
                              @NotNull BigDecimal unitCost) {}

    @Serdeable
    public record Request(String docNumber, Long supplierId, Long branchId, Long projectId,
                          LocalDate orderDate,
                          String notes, @NotEmpty @Valid List<ItemRequest> items) {}

    /** `lotControl`: none · lot · lot_expiry; con lote, la recepción pide el lote de lo que entra. */
    @Serdeable
    public record ItemResponse(Long id, Long productId, @Nullable String sku, String productName, BigDecimal qtyOrdered,
                               BigDecimal qtyReceived, BigDecimal unitCost, String lotControl) {}

    @Serdeable
    public record Response(Long id, String docNumber, Long supplierId, String supplierName,
                           Long branchId, String branchName, Long projectId,
                           LocalDate orderDate, BigDecimal total,
                           String status, String notes, List<ItemResponse> items) {}

    /**
     * Recepción: cantidades a recibir por renglón. Vacío = recibir todo lo pendiente.
     *
     * Un producto con lotes manda en `lots` de qué lote es lo que entra (un
     * renglón de la factura puede traer varios); las cantidades van en la
     * misma unidad que `quantity` (la de compra) y deben sumarla.
     */
    @Serdeable
    public record ReceiptItem(@NotNull Long itemId, @NotNull BigDecimal quantity,
                              @Nullable @Valid List<ReceiptLot> lots) {}

    /** Un lote de lo recibido: código, vencimiento y cuánto vino de él. */
    @Serdeable
    public record ReceiptLot(@NotBlank @Size(max = 40) String code, @Nullable LocalDate expiry,
                             @NotNull BigDecimal quantity) {}

    @Serdeable
    public record ReceiveRequest(List<ReceiptItem> items) {}
}
