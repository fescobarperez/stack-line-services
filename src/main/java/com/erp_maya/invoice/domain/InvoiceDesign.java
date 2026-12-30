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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.type.SqlTypes;

import java.time.Instant;

/**
 * Un diseño de factura del catálogo de la consola. Papel, base y opciones son lo que se está
 * editando: con lo que se imprime es con su última {@link InvoiceDesignVersion}.
 */
@Entity
@Table(name = "invoice_designs")
public class InvoiceDesign {

    /** Se ve solo en la consola. */
    public static final String DRAFT = "draft";
    /** Se puede habilitar a una empresa. */
    public static final String PUBLISHED = "published";
    /** Ya no se habilita a nadie más; quien lo tiene lo conserva. */
    public static final String RETIRED = "retired";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String status = DRAFT;

    /** Hecho a la medida de esa empresa; nulo = para cualquiera. */
    @Column(name = "company_id")
    private Long companyId;

    /** «Rollo estándar»: lo tienen todas y no se edita. Solo lo crea la migración. */
    @Column(nullable = false, updatable = false)
    private boolean standard;

    @Column(nullable = false)
    private String paper;

    @Column(nullable = false)
    private String base;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb", nullable = false)
    private InvoiceOptions options;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "updated_by")
    private String updatedBy;

    public InvoiceStyle style() { return new InvoiceStyle(paper, base, options); }

    public void apply(InvoiceStyle style) {
        this.paper = style.paper();
        this.base = style.base();
        this.options = style.options();
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }
    public boolean isStandard() { return standard; }
    public Instant getUpdatedAt() { return updatedAt; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
}
