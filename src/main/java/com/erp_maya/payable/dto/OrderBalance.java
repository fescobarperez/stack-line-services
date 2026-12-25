package com.erp_maya.payable.dto;

import io.micronaut.core.annotation.Introspected;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Lo que una orden de compra lleva ordenado en mercadería con existencias y
 * cuánto de eso ya cubrieron las facturas del proveedor.
 */
@Introspected
public record OrderBalance(Long id, String docNumber, Long supplierId, String supplierName, Long projectId,
                           LocalDate orderDate, BigDecimal ordered, BigDecimal invoiced) {

    /** La mercadería que falta por facturar; nunca negativa. */
    public BigDecimal pending() {
        return ordered.subtract(invoiced).max(BigDecimal.ZERO).setScale(2, java.math.RoundingMode.HALF_UP);
    }
}
