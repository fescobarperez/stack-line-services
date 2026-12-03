package com.erp_maya.catalog.dto;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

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
        Boolean vaccine
) {

    public static final int MAX_DESCRIPTION = 4000;
}
