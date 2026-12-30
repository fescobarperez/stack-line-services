package com.erp_maya.invoice.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;

import java.time.Instant;

/** Un diseño que la consola habilitó a una empresa. El estándar no se anota: lo tienen todas. */
@Entity
@Table(name = "company_invoice_designs")
public class CompanyInvoiceDesign {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "design_id", nullable = false)
    private Long designId;

    @CreationTimestamp
    @Column(name = "enabled_at", updatable = false)
    private Instant enabledAt;

    @Column(name = "enabled_by")
    private String enabledBy;

    public static CompanyInvoiceDesign of(Long companyId, Long designId, String enabledBy) {
        CompanyInvoiceDesign c = new CompanyInvoiceDesign();
        c.companyId = companyId;
        c.designId = designId;
        c.enabledBy = enabledBy;
        return c;
    }

    public Long getId() { return id; }
    public Long getCompanyId() { return companyId; }
    public Long getDesignId() { return designId; }
}
