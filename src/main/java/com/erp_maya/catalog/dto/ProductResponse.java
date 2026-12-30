package com.erp_maya.catalog.dto;

import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Serdeable
public record ProductResponse(
        Long id,
        String sku,
        String name,
        Long categoryId,
        String categoryName,
        BigDecimal price,
        BigDecimal cost,
        BigDecimal avgCost,
        String unit,
        String purchaseUnit,
        BigDecimal purchaseFactor,
        String itemType,
        Boolean tracksStock,
        BigDecimal minStock,
        String status,
        List<SupplierCostResponse> suppliers,
        BigDecimal height,
        BigDecimal width,
        BigDecimal depth,
        String dimensionUnit,
        /** manual · assistant. */
        String origin,
        /** NULL (normal) · pending · discarded. */
        String reviewStatus,
        String reviewNotes,
        Instant createdAt,
        /** Nulo sin foto; si no, va en ?v= de GET /api/products/{id}/image. */
        Long imageVersion,
        String description,
        /** none · lot · lot_expiry. */
        String lotControl,
        /** Anticipación propia del semáforo de vencimiento; nula = la de la empresa. */
        Integer expiryCriticalDays,
        Integer expiryWarningDays,
        /** Es una vacuna: pasa sola al carnet del paciente. */
        boolean vaccine,
        String brand,
        /** Los de la unidad del producto; los de cada otra unidad van en ella. */
        List<String> barcodes,
        /** De cuánto en cuánto se vende: 1 = solo enteros. */
        BigDecimal sellStep,
        /** Lo que hay en todas las sucursales. */
        BigDecimal stock,
        /** Las otras unidades en que se vende, también las que ya no ({@code active} falso). */
        List<SaleUnit> saleUnits,
        /** Precios por volumen en la unidad del producto, de menor a mayor cantidad. */
        List<ProductRequest.VolumePrice> volumePrices
) {

    /** @param price nulo = el precio del producto por lo que trae ({@code factor}) */
    @Serdeable
    public record SaleUnit(Long id, String name, BigDecimal factor, BigDecimal price, BigDecimal sellStep,
                           boolean preferred, boolean active, List<String> barcodes,
                           List<ProductRequest.VolumePrice> volumePrices) {}

    @Serdeable
    public record SupplierCostResponse(Long supplierId, String supplierName,
                                       BigDecimal unitCost, Boolean preferred) {}
}
