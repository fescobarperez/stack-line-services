package com.erp_maya.fel.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.time.Instant;

/**
 * Certificador FEL de una empresa. Uno a uno: la clave primaria ES el
 * company_id. La contraseña se guarda cifrada (CredentialCipher) y nunca sale
 * por la API.
 */
@Entity
@Table(name = "company_fel_settings")
public class CompanyFelSettings {

    @Id
    @Column(name = "company_id")
    private Long companyId;

    /** simulado · digifact */
    @Column(nullable = false)
    private String provider = "simulado";

    /** pruebas · produccion */
    @Column(nullable = false)
    private String environment = "pruebas";

    private String username;

    /** Cifrada con CREDENTIALS_KEY. Nunca sale por la API. */
    @Column(name = "password_enc")
    private String passwordEnc;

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
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
