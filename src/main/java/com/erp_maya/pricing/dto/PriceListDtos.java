package com.erp_maya.pricing.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public final class PriceListDtos {

    private PriceListDtos() {}

    /**
     * @param percentOff lo que baja del precio público; nulo = 0, solo cuentan sus precios propios
     * @param active     nulo = no cambia (al crearla, activa)
     */
    @Serdeable
    public record Request(@NotBlank @Size(max = 60) String name, @Nullable BigDecimal percentOff, @Nullable Boolean active) {}

    /**
     * @param clients   cuántos clientes la tienen
     * @param ownPrices cuántos productos llevan precio propio en ella
     */
    @Serdeable
    public record Response(Long id, String name, BigDecimal percentOff, boolean active, long clients, long ownPrices) {}

    /** El precio propio de un producto en la lista. Si ya tenía uno en esa unidad, lo cambia. */
    @Serdeable
    public record OwnPriceRequest(@NotNull Long productId, @Nullable Long saleUnitId, @NotNull BigDecimal price) {}

    /**
     * @param unit         en qué unidad es el precio
     * @param publicPrice  lo que paga quien no tiene lista
     * @param percentPrice lo que saldría con el porcentaje de la lista, si no tuviera precio propio
     */
    @Serdeable
    public record OwnPrice(Long id, Long productId, String sku, String productName, @Nullable Long saleUnitId, @Nullable String unit,
                           BigDecimal publicPrice, BigDecimal percentPrice, BigDecimal price) {}
}
