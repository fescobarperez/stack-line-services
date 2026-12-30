package com.erp_maya.platform.dto;

import com.erp_maya.invoice.InvoiceStyle;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.List;
import java.util.Map;

/** Diseños de factura y los que tiene cada empresa (API.md · «Diseños de factura»). */
public final class PlatformInvoiceDesignDtos {

    private PlatformInvoiceDesignDtos() {}

    @Serdeable
    public record CompanyRef(Long id, String name) {}

    /**
     * {@code style}: lo último guardado; {@code changed}: tiene cambios que ninguna factura lleva todavía.
     * {@code version}: la última publicada. {@code html}: {@code style} dibujado con una venta de ejemplo.
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record DesignView(Long id, String name, String status, boolean standard, @Nullable CompanyRef company,
                             InvoiceStyle style, @Nullable Integer version, boolean changed, long companiesCount,
                             @Nullable String updatedBy, @Nullable Instant updatedAt, String html) {}

    /** {@code bases}: las programadas para cada papel. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CatalogView(List<DesignView> designs, Map<String, List<String>> bases) {}

    /** {@code companyId} null = para cualquier empresa. */
    @Serdeable
    public record DesignIn(@Nullable String name, @Nullable Long companyId, @Nullable InvoiceStyle style) {}

    @Serdeable
    public record PreviewIn(@Nullable InvoiceStyle style, @Nullable String sample) {}

    @Serdeable
    public record PreviewView(String html) {}

    /** {@code style} y {@code version}: los publicados. {@code areas}: dónde lo usa hoy. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CompanyDesignView(Long id, String name, String status, boolean standard, boolean exclusive,
                                    InvoiceStyle style, int version, boolean enabled, List<String> areas) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record CompanyDesignsView(Long companyId, List<CompanyDesignView> designs) {}

    /** {@code confirm}: quitarlo aunque la empresa lo esté usando. */
    @Serdeable
    public record EnableIn(boolean enabled, @Nullable Boolean confirm) {}
}
