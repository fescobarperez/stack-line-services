package com.erp_maya.export.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/** Tablas que la pantalla ya tiene armadas y quiere en PDF. */
public final class ExportDtos {

    private ExportDtos() {}

    /**
     * @param title    nombre del documento («Mayor general»)
     * @param subtitle nota bajo el título: con qué criterio se sacó («DTE autorizados del mes»)
     * @param filters  los filtros aplicados, en el orden en que se leen; los vacíos no se muestran
     * @param lang     idioma de los textos que pone el ERP: «es» (por defecto) o «en»
     * @param signature lo que va bajo la línea para firmar («Firma del empleado»); null = sin firma
     */
    @Serdeable
    public record PdfRequest(@Nullable String title, @Nullable String subtitle, @Nullable String lang,
                             @Nullable String signature, @Nullable List<Filter> filters,
                             @Nullable List<Block> blocks) {}

    /** Un filtro con su nombre: «Período» → «01/12/2026 – 31/12/2026». */
    @Serdeable
    public record Filter(@Nullable String label, @Nullable String value) {}

    /**
     * Una tabla. Las celdas llegan como texto ya con formato: quien las muestra
     * en pantalla es quien sabe si 1500 es un importe o un conteo.
     *
     * @param totals última fila, resaltada
     * @param strong qué filas van en negrita (desde 0): los subtotales de un balance
     */
    @Serdeable
    public record Block(@Nullable String title, @Nullable List<Column> columns,
                        @Nullable List<List<String>> rows, @Nullable List<String> totals,
                        @Nullable List<Integer> strong) {}

    /** @param right alineada a la derecha: importes y cantidades */
    @Serdeable
    public record Column(@Nullable String title, boolean right) {}
}
