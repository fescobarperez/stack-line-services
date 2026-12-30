package com.erp_maya.invoice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/** Con qué diseño salen las facturas nuevas de un área de la empresa. Sin fila o sin diseño: el estándar. */
@Entity
@Table(name = "company_invoice_assignments")
public class CompanyInvoiceAssignment {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false, updatable = false)
    private Long companyId;

    /** Los mismos de {@link com.erp_maya.pos.domain.SaleOrigin}. */
    @Column(nullable = false, updatable = false)
    private String area;

    @Column(name = "design_id")
    private Long designId;

    /** Lo que la empresa escribe al pie, sin formato; nulo = las gracias de siempre. */
    private String footer;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    @Column(name = "updated_by")
    private String updatedBy;

    public static CompanyInvoiceAssignment of(Long companyId, String area) {
        CompanyInvoiceAssignment a = new CompanyInvoiceAssignment();
        a.companyId = companyId;
        a.area = area;
        return a;
    }

    public Long getId() { return id; }
    public Long getCompanyId() { return companyId; }
    public String getArea() { return area; }
    public Long getDesignId() { return designId; }
    public void setDesignId(Long designId) { this.designId = designId; }
    public String getFooter() { return footer; }
    public void setFooter(String footer) { this.footer = footer; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
}
