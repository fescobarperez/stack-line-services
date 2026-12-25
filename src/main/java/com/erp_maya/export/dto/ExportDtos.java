package com.erp_maya.export.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/** Tablas que la pantalla ya tiene armadas y quiere en PDF. */
public final class ExportDtos {

    private ExportDtos() {}

    /**
     * @param title    nombre del documento («Mayor general»)
     * @param subtitle período y filtros con que se sacó
     * @param lang     idioma de los textos que pone el ERP: «es» (por defecto) o «en»
     * @param signature lo que va bajo la línea para firmar («Firma del empleado»); null = sin firma
     */
    @Serdeable
    public record PdfRequest(@Nullable String title, @Nullable String subtitle, @Nullable String lang,
                             @Nullable String signature, @Nullable List<Block> blocks) {}

    /**
     * Una tabla. Las celdas llegan como texto ya con formato: quien las muestra
     * en pantalla es quien sabe si 1500 es un importe o un conteo.
     *
     * @param totals última fila, resaltada
     */
    @Serdeable
    public record Block(@Nullable String title, @Nullable List<Column> columns,
                        @Nullable List<List<String>> rows, @Nullable List<String> totals) {}

    /** @param right alineada a la derecha: importes y cantidades */
    @Serdeable
    public record Column(@Nullable String title, boolean right) {}
}
