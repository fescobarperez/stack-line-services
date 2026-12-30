package com.erp_maya.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Un código de barras de un producto. Puede tener varios; un código es de un solo producto de la empresa. */
@Entity
@Table(name = "product_barcodes")
public class ProductBarcode {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    /** De qué unidad de venta es: escanear el de la caja agrega una caja. Nulo = de la unidad del producto. */
    @Column(name = "sale_unit_id")
    private Long saleUnitId;

    @Column(nullable = false)
    private String code;

    public ProductBarcode() {}

    public ProductBarcode(Long companyId, Long productId, Long saleUnitId, String code) {
        this.companyId = companyId;
        this.productId = productId;
        this.saleUnitId = saleUnitId;
        this.code = code;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }

    public Long getSaleUnitId() { return saleUnitId; }
    public void setSaleUnitId(Long saleUnitId) { this.saleUnitId = saleUnitId; }

    public String getCode() { return code; }
    public void setCode(String code) { this.code = code; }
}
