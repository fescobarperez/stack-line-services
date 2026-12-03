package com.erp_maya.inventory.domain;

import com.erp_maya.catalog.domain.Product;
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

import java.time.Instant;
import java.time.LocalDate;

/**
 * Lote de un producto: código, vencimiento y estado. Es uno solo aunque esté
 * repartido en varias sucursales; el saldo de cada una vive en ProductStock.
 * «Vencido» no es un estado guardado: se calcula con la fecha.
 */
@Entity
@Table(name = "stock_lots")
public class StockLot {

    public static final String ACTIVO = "activo";
    public static final String CUARENTENA = "cuarentena";
    public static final String RETIRADO = "retirado";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id", nullable = false)
    private Product product;

    @Column(nullable = false)
    private String code;

    private LocalDate expiry;

    @Column(nullable = false)
    private String status = ACTIVO;

    @Column(name = "supplier_id")
    private Long supplierId;

    private String notes;

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    /** Vencido a la fecha dada: el día del vencimiento todavía se puede usar. */
    public boolean vencidoAl(LocalDate hoy) {
        return expiry != null && expiry.isBefore(hoy);
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public Product getProduct() { return product; }
    public void setProduct(Product product) { this.product = product; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }

    public LocalDate getExpiry() { return expiry; }
    public void setExpiry(LocalDate expiry) { this.expiry = expiry; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Long getSupplierId() { return supplierId; }
    public void setSupplierId(Long supplierId) { this.supplierId = supplierId; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
}
