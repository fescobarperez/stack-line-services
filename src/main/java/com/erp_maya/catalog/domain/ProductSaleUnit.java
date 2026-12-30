package com.erp_maya.catalog.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/**
 * Otra unidad en que se vende un producto: un quintal, una caja. La unidad del
 * producto (la de su existencia) no lleva fila aquí.
 */
@Entity
@Table(name = "product_sale_units")
public class ProductSaleUnit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "product_id", nullable = false)
    private Long productId;

    @Column(nullable = false)
    private String name;

    /** Cuántas unidades de la existencia trae. */
    @Column(nullable = false)
    private BigDecimal factor;

    /** Nulo = el precio del producto por lo que trae. */
    private BigDecimal price;

    @Column(name = "sell_step", nullable = false)
    private BigDecimal sellStep = BigDecimal.ONE;

    /** Es la que propone la caja; si ninguna lo es, propone la del producto. */
    @Column(nullable = false)
    private boolean preferred;

    /** Falso = ya no se vende así. No se borra si alguna venta la usó. */
    @Column(nullable = false)
    private boolean active = true;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public BigDecimal getFactor() { return factor; }
    public void setFactor(BigDecimal factor) { this.factor = factor; }

    public BigDecimal getPrice() { return price; }
    public void setPrice(BigDecimal price) { this.price = price; }

    public BigDecimal getSellStep() { return sellStep; }
    public void setSellStep(BigDecimal sellStep) { this.sellStep = sellStep; }

    public boolean isPreferred() { return preferred; }
    public void setPreferred(boolean preferred) { this.preferred = preferred; }

    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
