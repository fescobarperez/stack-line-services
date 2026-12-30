package com.erp_maya.invoice.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** Con qué diseño salen las facturas nuevas de cada área, elegido por la empresa. */
public final class CompanyInvoiceDesignDtos {

    private CompanyInvoiceDesignDtos() {}

    /**
     * @param areas   las del plan de la empresa
     * @param designs los que puede elegir; el estándar siempre está y va primero
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record View(List<Area> areas, List<Design> designs) {}

    /**
     * @param area     pos · salud · proyectos
     * @param designId nulo = el estándar
     * @param footer   su texto al pie, sin formato; nulo = las gracias de siempre
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Area(@NotNull String area, @Nullable Long designId, @Nullable String footer) {}

    /** @param logo si lleva el logo de la empresa */
    @Serdeable
    public record Design(Long id, String name, String paper, boolean standard, boolean logo) {}

    @Serdeable
    public record SaveRequest(@NotNull @Valid List<Area> areas) {}

    /**
     * @param html una venta inventada con los datos de la empresa
     * @param logo ok · missing · unreadable · unavailable; nulo si el diseño no lo lleva
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Preview(String html, String paper, @Nullable String logo) {}
}
