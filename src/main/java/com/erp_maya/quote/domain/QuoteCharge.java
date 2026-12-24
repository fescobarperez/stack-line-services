package com.erp_maya.quote.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Gasto/cargo manual de una cotización (mano de obra, luz, ganancia…).
 * fixed = value es monto absoluto; percent = value es % sobre el subtotal de
 * costo de la cotización. El gasto de materiales NO se guarda aquí: se deriva.
 */
@Entity
@Table(name = "quote_charges")
public class QuoteCharge {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "quote_id", nullable = false)
    private Long quoteId;

    @Column(name = "category_id")
    private Long categoryId;

    @Column(nullable = false)
    private String description;

    @Column(name = "calc_type", nullable = false)
    private String calcType = "fixed";

    @Column(nullable = false)
    private BigDecimal value = BigDecimal.ZERO;

    @Column(name = "computed_amount", nullable = false)
    private BigDecimal computedAmount = BigDecimal.ZERO;

    /** Si contó como gasto operativo: sigue a su concepto mientras la cotización se arma y queda fijo al enviarla. */
    @Column(name = "is_operating")
    private Boolean operating;

    @Column(name = "sort_order", nullable = false)
    private Integer sortOrder = 0;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }
    public Long getQuoteId() { return quoteId; }
    public void setQuoteId(Long quoteId) { this.quoteId = quoteId; }
    public Long getCategoryId() { return categoryId; }
    public void setCategoryId(Long categoryId) { this.categoryId = categoryId; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getCalcType() { return calcType; }
    public void setCalcType(String calcType) { this.calcType = calcType; }
    public BigDecimal getValue() { return value; }
    public void setValue(BigDecimal value) { this.value = value; }
    public BigDecimal getComputedAmount() { return computedAmount; }
    public void setComputedAmount(BigDecimal computedAmount) { this.computedAmount = computedAmount; }
    public Boolean getOperating() { return operating; }
    public void setOperating(Boolean operating) { this.operating = operating; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
