package com.erp_maya.fel.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Certificador FEL que la consola le asignó a una empresa. Uno a uno: la clave
 * primaria ES el company_id. La contraseña se guarda cifrada (CredentialCipher)
 * y nunca sale por la API.
 */
@Entity
@Table(name = "company_fel_settings")
public class CompanyFelSettings {

    @Id
    @Column(name = "company_id")
    private Long companyId;

    /** Código del certificador ({@link FelCertifier#getCode()}); «simulado» = ninguno. */
    @Column(nullable = false)
    private String provider = "simulado";

    /** pruebas · produccion */
    @Column(nullable = false)
    private String environment = "pruebas";

    private String username;

    /** Cifrada con CREDENTIALS_KEY. Nunca sale por la API. */
    @Column(name = "password_enc")
    private String passwordEnc;

    /** false = el certificador solo consulta NIT y los DTE se simulan. */
    @Column(nullable = false)
    private boolean certify;

    /** El nombre del emisor como lo tiene la SAT. */
    @Column(name = "issuer_name")
    private String issuerName;

    /** Escenario de la frase tipo 1: 1 = pagos trimestrales ISR, 2 = retención definitiva ISR. */
    @Column(name = "isr_phrase")
    private Integer isrPhrase;

    @Column(name = "iva_withholder", nullable = false)
    private boolean ivaWithholder;

    /** El establecimiento con que factura una sucursal que no tiene el suyo. */
    @Column(name = "establishment_code")
    private Integer establishmentCode;

    @Column(name = "establishment_name")
    private String establishmentName;

    private String address;

    @Column(name = "postal_code")
    private String postalCode;

    private String municipality;

    private String department;

    /** Desde este total la factura exige NIT o DPI; nulo = sin tope. */
    @Column(name = "final_consumer_max")
    private BigDecimal finalConsumerMax;

    /** Operador de la consola que lo asignó o lo cambió. */
    @Column(name = "updated_by")
    private String updatedBy;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getEnvironment() { return environment; }
    public void setEnvironment(String environment) { this.environment = environment; }
    public String getUsername() { return username; }
    public void setUsername(String username) { this.username = username; }
    public String getPasswordEnc() { return passwordEnc; }
    public void setPasswordEnc(String passwordEnc) { this.passwordEnc = passwordEnc; }
    public boolean isCertify() { return certify; }
    public void setCertify(boolean certify) { this.certify = certify; }
    public boolean isIvaWithholder() { return ivaWithholder; }
    public void setIvaWithholder(boolean ivaWithholder) { this.ivaWithholder = ivaWithholder; }
    public String getIssuerName() { return issuerName; }
    public void setIssuerName(String issuerName) { this.issuerName = issuerName; }
    public Integer getIsrPhrase() { return isrPhrase; }
    public void setIsrPhrase(Integer isrPhrase) { this.isrPhrase = isrPhrase; }
    public Integer getEstablishmentCode() { return establishmentCode; }
    public void setEstablishmentCode(Integer establishmentCode) { this.establishmentCode = establishmentCode; }
    public String getEstablishmentName() { return establishmentName; }
    public void setEstablishmentName(String establishmentName) { this.establishmentName = establishmentName; }
    public String getAddress() { return address; }
    public void setAddress(String address) { this.address = address; }
    public String getPostalCode() { return postalCode; }
    public void setPostalCode(String postalCode) { this.postalCode = postalCode; }
    public String getMunicipality() { return municipality; }
    public void setMunicipality(String municipality) { this.municipality = municipality; }
    public String getDepartment() { return department; }
    public void setDepartment(String department) { this.department = department; }
    public BigDecimal getFinalConsumerMax() { return finalConsumerMax; }
    public void setFinalConsumerMax(BigDecimal finalConsumerMax) { this.finalConsumerMax = finalConsumerMax; }
    public String getUpdatedBy() { return updatedBy; }
    public void setUpdatedBy(String updatedBy) { this.updatedBy = updatedBy; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
