package com.erp_maya.invoice.domain;

import com.erp_maya.invoice.InvoiceIssuer;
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
import java.util.Objects;

/**
 * Con qué se imprimió una factura: la versión del diseño, lo que puso la empresa y quién la
 * emitió. No cambia nunca; las facturas que salieron igual comparten la misma.
 */
@Entity
@Immutable
@Table(name = "company_invoice_looks")
public class CompanyInvoiceLook {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "design_version_id", nullable = false)
    private Long designVersionId;

    @Column(name = "logo_id")
    private Long logoId;

    private String color;

    private String footer;

    @Column(name = "trade_name", nullable = false)
    private String tradeName;

    @Column(name = "legal_name", nullable = false)
    private String legalName;

    private String nit;

    private String address;

    private String phone;

    @Column(name = "branch_name")
    private String branchName;

    @CreationTimestamp
    @Column(name = "created_at")
    private Instant createdAt;

    public static CompanyInvoiceLook of(Long companyId, Long designVersionId, @Nullable Long logoId, @Nullable String color,
                                        @Nullable String footer, InvoiceIssuer issuer) {
        CompanyInvoiceLook l = new CompanyInvoiceLook();
        l.companyId = companyId;
        l.designVersionId = designVersionId;
        l.logoId = logoId;
        l.color = color;
        l.footer = footer;
        l.tradeName = issuer.tradeName();
        l.legalName = issuer.legalName();
        l.nit = issuer.nit();
        l.address = issuer.address();
        l.phone = issuer.phone();
        l.branchName = issuer.branchName();
        return l;
    }

    /** Imprimiría lo mismo. */
    public boolean igualA(CompanyInvoiceLook otro) {
        return companyId.equals(otro.companyId) && designVersionId.equals(otro.designVersionId) && Objects.equals(logoId, otro.logoId)
                && Objects.equals(color, otro.color) && Objects.equals(footer, otro.footer) && issuer().equals(otro.issuer());
    }

    public InvoiceIssuer issuer() { return new InvoiceIssuer(tradeName, legalName, nit, address, phone, branchName); }

    public Long getId() { return id; }
    public Long getCompanyId() { return companyId; }
    public Long getDesignVersionId() { return designVersionId; }
    public Long getLogoId() { return logoId; }
    public String getColor() { return color; }
    public String getFooter() { return footer; }
}
