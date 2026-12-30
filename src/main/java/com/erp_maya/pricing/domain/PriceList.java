package com.erp_maya.pricing.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/** Una lista de precios: «Mayorista», «Contratista». Se asigna en la ficha del cliente. */
@Entity
@Table(name = "price_lists")
public class PriceList {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(nullable = false)
    private String name;

    /** Lo que baja del precio público. 0 = solo cuentan sus precios propios. */
    @Column(name = "percent_off", nullable = false)
    private BigDecimal percentOff = BigDecimal.ZERO;

    /** Falso = sus clientes pagan el precio público hasta que se reactive. */
    @Column(nullable = false)
    private boolean active = true;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public BigDecimal getPercentOff() { return percentOff; }
    public void setPercentOff(BigDecimal percentOff) { this.percentOff = percentOff; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
