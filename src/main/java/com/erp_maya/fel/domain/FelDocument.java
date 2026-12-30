package com.erp_maya.fel.domain;

import com.erp_maya.pos.domain.Sale;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;

/** Documento tributario electrónico (DTE) emitido a SAT (FEL). */
@Entity
@Table(name = "fel_documents")
public class FelDocument {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sale_id")
    private Sale sale;

    @Column(name = "dte_type", nullable = false)
    private String dteType;

    private String series;

    private String number;

    private String uuid;

    @Column(name = "authorization_number")
    private String authorizationNumber;

    @Column(name = "receptor_name")
    private String receptorName;

    @Column(name = "receptor_nit")
    private String receptorNit;

    @Column(name = "taxable_amount")
    private BigDecimal taxableAmount = BigDecimal.ZERO;

    @Column(name = "exempt_amount")
    private BigDecimal exemptAmount = BigDecimal.ZERO;

    private BigDecimal tax = BigDecimal.ZERO;

    private BigDecimal total = BigDecimal.ZERO;

    private String status = "pending";

    @Column(name = "issued_at")
    private Instant issuedAt;

    @Column(name = "certified_at")
    private Instant certifiedAt;

    private String xml;

    /** El documento con que se anuló, firmado por el certificador: es otro, no el de la factura. */
    @Column(name = "annulment_xml")
    private String annulmentXml;

    /** Contra qué se certifica: simulado (no sale del ERP), pruebas o produccion. */
    @Column(nullable = false)
    private String mode = "simulado";

    /** Identifica el documento ante el certificador: enviarlo dos veces no emite dos facturas. */
    private String reference;

    @Column(nullable = false)
    private int attempts;

    /** Se envió y no se sabe qué contestaron: puede estar certificado. */
    @Column(nullable = false)
    private boolean unanswered;

    /** Por qué no se ha certificado. */
    @Column(name = "last_error")
    private String lastError;

    @Column(name = "next_attempt_at")
    private Instant nextAttemptAt;

    /** Alguien lo está enviando; pasada esta hora se puede volver a tomar. */
    @Column(name = "sending_until")
    private Instant sendingUntil;

    @Column(name = "issuer_nit")
    private String issuerNit;

    @Column(name = "issuer_name")
    private String issuerName;

    /** Las frases de la SAT con que se emitió, para el ticket. */
    private String phrases;

    @Column(name = "certifier_nit")
    private String certifierNit;

    @Column(name = "certifier_name")
    private String certifierName;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    /** Anulación del DTE ante la SAT (simulada, como la certificación). */
    @Column(name = "annulled_at")
    private Instant annulledAt;

    @Column(name = "annul_reason")
    private String annulReason;

    public Instant getAnnulledAt() { return annulledAt; }
    public void setAnnulledAt(Instant annulledAt) { this.annulledAt = annulledAt; }

    public String getAnnulReason() { return annulReason; }
    public void setAnnulReason(String annulReason) { this.annulReason = annulReason; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public Sale getSale() { return sale; }
    public void setSale(Sale sale) { this.sale = sale; }

    public String getDteType() { return dteType; }
    public void setDteType(String dteType) { this.dteType = dteType; }

    public String getSeries() { return series; }
    public void setSeries(String series) { this.series = series; }

    public String getNumber() { return number; }
    public void setNumber(String number) { this.number = number; }

    public String getUuid() { return uuid; }
    public void setUuid(String uuid) { this.uuid = uuid; }

    public String getAuthorizationNumber() { return authorizationNumber; }
    public void setAuthorizationNumber(String authorizationNumber) { this.authorizationNumber = authorizationNumber; }

    public String getReceptorName() { return receptorName; }
    public void setReceptorName(String receptorName) { this.receptorName = receptorName; }

    public String getReceptorNit() { return receptorNit; }
    public void setReceptorNit(String receptorNit) { this.receptorNit = receptorNit; }

    public BigDecimal getTaxableAmount() { return taxableAmount; }
    public void setTaxableAmount(BigDecimal taxableAmount) { this.taxableAmount = taxableAmount; }

    public BigDecimal getExemptAmount() { return exemptAmount; }
    public void setExemptAmount(BigDecimal exemptAmount) { this.exemptAmount = exemptAmount; }

    public BigDecimal getTax() { return tax; }
    public void setTax(BigDecimal tax) { this.tax = tax; }

    public BigDecimal getTotal() { return total; }
    public void setTotal(BigDecimal total) { this.total = total; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Instant getIssuedAt() { return issuedAt; }
    public void setIssuedAt(Instant issuedAt) { this.issuedAt = issuedAt; }

    public Instant getCertifiedAt() { return certifiedAt; }
    public void setCertifiedAt(Instant certifiedAt) { this.certifiedAt = certifiedAt; }

    public String getXml() { return xml; }
    public void setXml(String xml) { this.xml = xml; }

    public String getAnnulmentXml() { return annulmentXml; }
    public void setAnnulmentXml(String annulmentXml) { this.annulmentXml = annulmentXml; }

    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    public String getReference() { return reference; }
    public void setReference(String reference) { this.reference = reference; }
    public int getAttempts() { return attempts; }
    public void setAttempts(int attempts) { this.attempts = attempts; }
    public boolean isUnanswered() { return unanswered; }
    public void setUnanswered(boolean unanswered) { this.unanswered = unanswered; }
    public String getLastError() { return lastError; }
    public void setLastError(String lastError) { this.lastError = lastError; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public void setNextAttemptAt(Instant nextAttemptAt) { this.nextAttemptAt = nextAttemptAt; }
    public Instant getSendingUntil() { return sendingUntil; }
    public void setSendingUntil(Instant sendingUntil) { this.sendingUntil = sendingUntil; }
    public String getIssuerNit() { return issuerNit; }
    public void setIssuerNit(String issuerNit) { this.issuerNit = issuerNit; }
    public String getIssuerName() { return issuerName; }
    public void setIssuerName(String issuerName) { this.issuerName = issuerName; }
    public String getPhrases() { return phrases; }
    public void setPhrases(String phrases) { this.phrases = phrases; }
    public String getCertifierNit() { return certifierNit; }
    public void setCertifierNit(String certifierNit) { this.certifierNit = certifierNit; }
    public String getCertifierName() { return certifierName; }
    public void setCertifierName(String certifierName) { this.certifierName = certifierName; }
}
