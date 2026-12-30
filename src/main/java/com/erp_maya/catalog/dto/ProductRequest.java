package com.erp_maya.catalog.dto;

import io.micronaut.core.annotation.Creator;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

@Serdeable
public record ProductRequest(
        @NotBlank String sku,
        @NotBlank String name,
        Long categoryId,
        BigDecimal price,
        BigDecimal cost,
        String unit,
        String purchaseUnit,
        BigDecimal purchaseFactor,
        String itemType,
        Boolean tracksStock,
        BigDecimal minStock,
        String status,
        Long supplierId,
        BigDecimal supplierCost,
        /** Medida estándar (opcional) y su unidad; m si no se indica. */
        BigDecimal height,
        BigDecimal width,
        BigDecimal depth,
        String dimensionUnit,
        /**
         * Descripción. Nula = no se toca (quien edita sin conocer el campo no la
         * borra); vacía = se quita.
         */
        @Size(max = ProductRequest.MAX_DESCRIPTION) String description,
        /**
         * Control de lotes: none · lot · lot_expiry. Nulo = no se toca (al
         * crear, none): quien edita sin conocer el campo no lo cambia.
         */
        String lotControl,
        /**
         * Anticipación propia del semáforo de vencimiento (días). Nula = la de
         * la empresa. Se guarda tal cual viene, igual que el mínimo.
         */
        Integer expiryCriticalDays,
        Integer expiryWarningDays,
        /**
         * Es una vacuna (pasa sola al carnet del paciente al cerrar los insumos
         * de la cita). Nulo = no se toca.
         */
        Boolean vaccine,
        /** Marca. Nula = no se toca; vacía = se quita. */
        @Size(max = 80) String brand,
        /** Códigos de barras de la unidad del producto. Nulo = no se tocan; vacío = se quitan todos. */
        List<String> barcodes,
        /** De cuánto en cuánto se vende. Nulo = no se toca (al crear, el de su unidad de medida). */
        BigDecimal sellStep,
        /**
         * Las otras unidades en que se vende. Nulo = no se tocan. La que no venga deja de
         * venderse: se borra, o se desactiva si alguna venta ya la usó.
         */
        List<SaleUnit> saleUnits,
        /** Precios por volumen en la unidad del producto. Nulo = no se tocan; vacío = se quitan todos. */
        @Nullable List<VolumePrice> volumePrices
) {

    public static final int MAX_DESCRIPTION = 4000;

    @Creator
    public ProductRequest {}

    /** Sin tocar los precios por volumen. */
    public ProductRequest(String sku, String name, Long categoryId, BigDecimal price, BigDecimal cost, String unit, String purchaseUnit,
                          BigDecimal purchaseFactor, String itemType, Boolean tracksStock, BigDecimal minStock, String status,
                          Long supplierId, BigDecimal supplierCost, BigDecimal height, BigDecimal width, BigDecimal depth,
                          String dimensionUnit, String description, String lotControl, Integer expiryCriticalDays,
                          Integer expiryWarningDays, Boolean vaccine, String brand, List<String> barcodes, BigDecimal sellStep,
                          List<SaleUnit> saleUnits) {
        this(sku, name, categoryId, price, cost, unit, purchaseUnit, purchaseFactor, itemType, tracksStock, minStock, status,
                supplierId, supplierCost, height, width, depth, dimensionUnit, description, lotControl, expiryCriticalDays,
                expiryWarningDays, vaccine, brand, barcodes, sellStep, saleUnits, null);
    }

    /** «Desde {@code minQuantity}, a {@code price}», para todos los clientes. */
    @Serdeable
    public record VolumePrice(BigDecimal minQuantity, BigDecimal price) {}

    /**
     * @param factor   cuántas unidades de la existencia trae
     * @param price    nulo = el precio del producto por lo que trae
     * @param sellStep de cuánto en cuánto se vende; nulo = de una en una
     * @param preferred es la que propone la caja
     * @param barcodes nulo = no se tocan
     * @param volumePrices nulo = no se tocan
     */
    @Serdeable
    public record SaleUnit(@Nullable Long id, String name, BigDecimal factor, @Nullable BigDecimal price,
                           @Nullable BigDecimal sellStep, @Nullable Boolean preferred, @Nullable List<String> barcodes,
                           @Nullable List<VolumePrice> volumePrices) {

        @Creator
        public SaleUnit {}

        /** Sin tocar los precios por volumen. */
        public SaleUnit(Long id, String name, BigDecimal factor, BigDecimal price, BigDecimal sellStep, Boolean preferred,
                        List<String> barcodes) {
            this(id, name, factor, price, sellStep, preferred, barcodes, null);
        }
    }
}
