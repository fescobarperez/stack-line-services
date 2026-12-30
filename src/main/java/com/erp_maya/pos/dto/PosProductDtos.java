package com.erp_maya.pos.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.util.List;

/** Los productos como los ve la caja: solo lo que pinta y lo que necesita para vender. Sin costos ni proveedores. */
public final class PosProductDtos {

    private PosProductDtos() {}

    @Serdeable
    public record Product(
            Long id, String sku, String name, String brand,
            Long categoryId, String categoryName,
            /** El público. Lo que se cobra puede ser menos: ver {@code tiers}. */
            BigDecimal price, String unit,
            /** De cuánto en cuánto se vende: 1 = solo enteros. */
            BigDecimal sellStep,
            boolean tracksStock,
            /** Lleva lotes: sin existencia no se vende, diga lo que diga la política de la caja. */
            boolean usesLots,
            BigDecimal minStock,
            /** Nulo sin foto. */
            Long imageVersion,
            /** Lo que se puede vender en la sucursal del turno; sin turno, en todas. */
            BigDecimal stock,
            /** Lo que hay en las demás sucursales. */
            BigDecimal stockElsewhere,
            /** Tiene justo el código de barras o el SKU que se buscó: Enter lo agrega sin preguntar. */
            boolean exact,
            /**
             * De qué unidad es el código de barras que se buscó: 0 = de la del producto (la pieza);
             * nulo = no se buscó por código de barras y entra la que propone la caja.
             */
            @Nullable Long scannedUnitId,
            /** Las otras unidades en que se vende hoy. Vacío = solo en la suya. */
            List<SaleUnit> saleUnits,
            /** Los precios bajo el público para el cliente que se pidió, de menor a mayor cantidad. */
            List<Tier> tiers) {}

    /**
     * Desde esa cantidad se cobra ese precio. La caja no calcula nada: busca aquí el
     * último que alcanza, y el siguiente le dice cuánto falta para que baje.
     *
     * @param source list = por la lista del cliente; volume = por la cantidad
     */
    @Serdeable
    public record Tier(BigDecimal min, BigDecimal price, String source) {}

    /**
     * @param factor    cuántas unidades de la existencia trae
     * @param price     el público: el suyo o el del producto por lo que trae
     * @param preferred es la que entra al tocar el producto
     */
    @Serdeable
    public record SaleUnit(Long id, String name, BigDecimal factor, BigDecimal price, BigDecimal sellStep, boolean preferred,
                           List<Tier> tiers) {}
}
