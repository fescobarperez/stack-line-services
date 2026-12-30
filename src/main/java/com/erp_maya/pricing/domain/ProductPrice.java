package com.erp_maya.pricing.domain;

import io.micronaut.core.annotation.Nullable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/**
 * Otro precio de un producto además del público: el propio de una lista, o el de
 * volumen («desde 12, Q 5.90»), que es para todos y no lleva lista.
 */
@Entity
@Table(name = "product_prices")
public class ProductPrice {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    /** En cuál de sus otras unidades. Nulo = en la del producto. */
    @Column(name = "sale_unit_id")
    private Long saleUnitId;

    @Column(name = "price_list_id")
    private Long priceListId;

    /** Desde qué cantidad vale, en esa unidad. 0 = desde la primera. */
    @Column(name = "min_quantity", nullable = false)
    private BigDecimal minQuantity = BigDecimal.ZERO;

    @Column(nullable = false)
    private BigDecimal price;

    protected ProductPrice() {}

    public ProductPrice(Long companyId, Long productId, @Nullable Long saleUnitId, @Nullable Long priceListId,
                        BigDecimal minQuantity, BigDecimal price) {
        this.companyId = companyId;
        this.productId = productId;
        this.saleUnitId = saleUnitId;
        this.priceListId = priceListId;
        this.minQuantity = minQuantity;
        this.price = price;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }

    public Long getSaleUnitId() { return saleUnitId; }
    public void setSaleUnitId(Long saleUnitId) { this.saleUnitId = saleUnitId; }

    public Long getPriceListId() { return priceListId; }
    public void setPriceListId(Long priceListId) { this.priceListId = priceListId; }

    public BigDecimal getMinQuantity() { return minQuantity; }
    public void setMinQuantity(BigDecimal minQuantity) { this.minQuantity = minQuantity; }

    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }
}
