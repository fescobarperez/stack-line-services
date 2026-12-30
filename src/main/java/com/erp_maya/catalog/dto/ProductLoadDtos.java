package com.erp_maya.catalog.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Carga del catálogo desde un archivo que la pantalla ya leyó. */
public final class ProductLoadDtos {

    private ProductLoadDtos() {}

    /** Una fila: su número en el archivo, para encontrarla, y el texto de cada celda en el orden de {@code fields}. */
    @Serdeable
    public record RowRequest(@NotNull Integer row, @NotNull List<String> values) {}

    /**
     * @param branchId la sucursal donde entra la existencia inicial
     * @param fields   qué trae cada columna: sku, barcodes, name, brand, category, unit, price, cost, minStock,
     *                 stock, sellStep y, por cada unidad de venta adicional (1 y 2), unit1, unit1Factor,
     *                 unit1Price y unit1Barcodes. Van una vez y no en cada fila: con miles, pesaban más que los datos
     */
    @Serdeable
    public record Request(@NotBlank @Size(max = 200) String fileName, @NotNull Long branchId, @NotEmpty List<String> fields,
                          @NotEmpty @Valid List<RowRequest> rows) {}

    /**
     * @param status          review (sin guardar), saving (a medias) o done
     * @param saved           cuántas ya se guardaron
     * @param openingProducts en cuántos entra la existencia inicial
     * @param stockSkipped    cuántas traen existencia que no entra, casi siempre porque ya tienen movimientos
     * @param newUnits        unidades que no están en Unidades de Medida: pueden ser un error al escribir
     */
    @Serdeable
    public record Load(Long id, String fileName, Long branchId, String branchName, @Nullable String userName, String status,
                       Instant createdAt, @Nullable Instant finishedAt, int rows, int creates, int updates, int same, int errors,
                       int notes, int saved, int openingProducts, BigDecimal openingValue, int stockSkipped,
                       List<String> newCategories, List<String> newUnits) {}

    /**
     * @param action  create, update, same o error
     * @param message qué hay que corregir
     * @param note    un aviso que no impide guardarla
     */
    @Serdeable
    public record Row(int row, String action, @Nullable Long productId, @Nullable String message, @Nullable String note,
                      @Nullable BigDecimal opening, Map<String, String> cells) {}
}
