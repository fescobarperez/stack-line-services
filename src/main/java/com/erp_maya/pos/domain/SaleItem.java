package com.erp_maya.pos.domain;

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

import java.math.BigDecimal;

/** Renglón de una venta. Guarda el precio unitario histórico. */
@Entity
@Table(name = "sale_items")
public class SaleItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sale_id", nullable = false)
    private Sale sale;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private Product product;

    @Column(nullable = false)
    private BigDecimal quantity;

    @Column(name = "unit_price", nullable = false)
    private BigDecimal unitPrice;

    /** La unidad en que se vendió. Nulo = en la del producto. */
    @Column(name = "sale_unit_id")
    private Long saleUnitId;

    /** Su nombre el día de la venta: cambiar la ficha después no cambia lo vendido. */
    @Column(name = "unit_name")
    private String unitName;

    /** Cuántas unidades de la existencia traía ese día. */
    @Column(name = "unit_factor", nullable = false)
    private BigDecimal unitFactor = BigDecimal.ONE;

    /** Lo que movió de la existencia. Nulo = lo mismo que `quantity` (lo vendido antes de la 145). */
    @Column(name = "stock_quantity")
    private BigDecimal stockQuantity;

    private BigDecimal discount = BigDecimal.ZERO;

    /**
     * De dónde sale el descuento: 'promo' lo aprobó quien configuró la
     * promoción, 'manual' es criterio del cajero y es el que puede requerir
     * autorización. 'none' = sin descuento.
     */
    @Column(name = "discount_source", nullable = false)
    private String discountSource = "none";

    /** La promoción aplicada, cuando discountSource = 'promo'. */
    @Column(name = "promotion_id")
    private Long promotionId;

    @Column(name = "line_total", nullable = false)
    private BigDecimal lineTotal;

    /** Texto del renglón cuando no hay producto: anticipo, avance, mano de obra. */
    @Column(name = "concept")
    private String concept;

    /** El nombre y el código del producto el día de la venta: es lo que dice la factura aunque la ficha cambie. */
    @Column(name = "product_name")
    private String productName;

    @Column(name = "product_code")
    private String productCode;

    /** En una nota de crédito, el renglón de la venta original que se devuelve (118). */
    @Column(name = "related_item_id")
    private Long relatedItemId;

    public Long getRelatedItemId() { return relatedItemId; }
    public void setRelatedItemId(Long relatedItemId) { this.relatedItemId = relatedItemId; }

    public String getDiscountSource() { return discountSource; }
    public void setDiscountSource(String discountSource) { this.discountSource = discountSource; }
    public Long getPromotionId() { return promotionId; }
    public void setPromotionId(Long promotionId) { this.promotionId = promotionId; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public Sale getSale() { return sale; }
    public void setSale(Sale sale) { this.sale = sale; }

    public Product getProduct() { return product; }
    public void setProduct(Product product) { this.product = product; }

    public BigDecimal getQuantity() { return quantity; }
    public void setQuantity(BigDecimal quantity) { this.quantity = quantity; }

    public Long getSaleUnitId() { return saleUnitId; }
    public void setSaleUnitId(Long saleUnitId) { this.saleUnitId = saleUnitId; }

    public String getUnitName() { return unitName; }
    public void setUnitName(String unitName) { this.unitName = unitName; }

    public BigDecimal getUnitFactor() { return unitFactor; }
    public void setUnitFactor(BigDecimal unitFactor) { this.unitFactor = unitFactor; }

    public BigDecimal getStockQuantity() { return stockQuantity != null ? stockQuantity : quantity; }
    public void setStockQuantity(BigDecimal stockQuantity) { this.stockQuantity = stockQuantity; }

    /** Cómo se dice en el ticket: «2 Quintal». Nulo en un renglón sin producto. */
    public String unitLabel() {
        return unitName != null ? unitName : product != null ? product.getUnit() : null;
    }

    /** Lo que dice la factura: el nombre con que se vendió o, en un servicio, su concepto. */
    public String description() {
        return productName != null ? productName : product != null ? product.getName() : concept;
    }

    /** El código con que se vendió; nulo en un servicio. */
    public String code() {
        return productCode != null ? productCode : product != null ? product.getSku() : null;
    }

    /** Anota cómo se llama hoy el producto. */
    public void nameAs(String name, String code) {
        this.productName = name;
        this.productCode = code;
    }

    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }

    public BigDecimal getDiscount() { return discount; }
    public void setDiscount(BigDecimal discount) { this.discount = discount; }

    public String getConcept() { return concept; }
    public void setConcept(String concept) { this.concept = concept; }

    public BigDecimal getLineTotal() { return lineTotal; }
    public void setLineTotal(BigDecimal lineTotal) { this.lineTotal = lineTotal; }
}
