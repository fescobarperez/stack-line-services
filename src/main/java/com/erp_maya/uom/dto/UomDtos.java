package com.erp_maya.uom.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public final class UomDtos {

    private UomDtos() {}

    @Serdeable
    public record UnitRequest(@NotBlank String code, @NotBlank String name, String symbol,
                              String uomType, Boolean isBase, Boolean active,
                              /** De cuánto en cuánto se vende. Nulo = no se toca (al crear, 1: solo enteros). */
                              @Nullable BigDecimal sellStep) {}

    @Serdeable
    public record UnitResponse(Long id, String code, String name, String symbol, String uomType,
                               Boolean isBase, Boolean active, BigDecimal sellStep) {}

    /**
     * En qué se compra un producto y cuántas unidades de existencia trae.
     * Sin unidad, se compra como se guarda.
     */
    @Serdeable
    public record PurchaseUnitRequest(@Nullable @Size(max = 40) String purchaseUnit, @Nullable BigDecimal purchaseFactor) {}

    @Serdeable
    public record PurchaseUnitResponse(Long productId, String unit, @Nullable String purchaseUnit,
                                       BigDecimal purchaseFactor) {}

    @Serdeable
    public record ConversionRequest(@NotNull Long fromUomId, @NotNull Long toUomId, @NotNull BigDecimal factor) {}

    @Serdeable
    public record ConversionResponse(Long id, Long fromUomId, String fromUomCode,
                                     Long toUomId, String toUomCode, BigDecimal factor) {}
}
