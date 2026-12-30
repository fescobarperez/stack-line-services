package com.erp_maya.invoice.domain;

import com.erp_maya.invoice.InvoiceLook;
import io.micronaut.core.annotation.Nullable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;

import java.time.Instant;
import java.util.Base64;

/** Un logo de la empresa, listo para el papel. Subir otro crea otra fila: las facturas emitidas conservan el suyo. */
@Entity
@Immutable
@Table(name = "company_invoice_logos")
public class CompanyInvoiceLogo {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "source_url", nullable = false)
    private String sourceUrl;

    /** PNG; nulo si el archivo no se puede leer. */
    private byte[] image;

    private Integer width;

    private Integer height;

    @CreationTimestamp
    @Column(name = "created_at")
    private Instant createdAt;

    /** @param png nulo si no se puede leer: queda anotado para no volver a bajarlo en cada venta */
    public static CompanyInvoiceLogo of(Long companyId, String sourceUrl, @Nullable byte[] png, @Nullable Integer width, @Nullable Integer height) {
        CompanyInvoiceLogo l = new CompanyInvoiceLogo();
        l.companyId = companyId;
        l.sourceUrl = sourceUrl;
        l.image = png;
        l.width = width;
        l.height = height;
        return l;
    }

    public boolean legible() { return image != null; }

    public @Nullable InvoiceLook.Logo paraElPapel() {
        return image == null ? null
                : new InvoiceLook.Logo("data:image/png;base64," + Base64.getEncoder().encodeToString(image), width, height);
    }

    public Long getId() { return id; }
    public Long getCompanyId() { return companyId; }
    public String getSourceUrl() { return sourceUrl; }
}
