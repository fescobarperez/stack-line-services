package com.erp_maya.invoice.domain;

import com.erp_maya.invoice.InvoiceOptions;
import com.erp_maya.invoice.InvoiceStyle;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/** Una publicación de un diseño. No cambia nunca: hay facturas emitidas con ella y se reimprimen igual. */
@Entity
@Immutable
@Table(name = "invoice_design_versions")
public class InvoiceDesignVersion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "design_id", nullable = false)
    private Long designId;

    @Column(nullable = false)
    private int version;

    @Column(nullable = false)
    private String paper;

    @Column(nullable = false)
    private String base;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private InvoiceOptions options;

    @CreationTimestamp
    @Column(name = "published_at")
    private Instant publishedAt;

    @Column(name = "published_by")
    private String publishedBy;

    public static InvoiceDesignVersion of(InvoiceDesign design, int version, String publishedBy) {
        InvoiceDesignVersion v = new InvoiceDesignVersion();
        v.designId = design.getId();
        v.version = version;
        v.paper = design.style().paper();
        v.base = design.style().base();
        v.options = design.style().options();
        v.publishedBy = publishedBy;
        return v;
    }

    public InvoiceStyle style() { return new InvoiceStyle(paper, base, options); }

    public Long getId() { return id; }
    public Long getDesignId() { return designId; }
    public int getVersion() { return version; }
}
