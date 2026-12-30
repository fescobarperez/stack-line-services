package com.erp_maya.dashboard.repository;

import com.erp_maya.pos.domain.SaleItem;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Pageable;

import java.time.Instant;
import java.util.List;

/** Agregaciones del dashboard sobre líneas de venta. */
@Repository
public interface DashboardSaleItemRepository extends JpaRepository<SaleItem, Long> {

    /** [ productId, sku, name, SUM(qty), SUM(lineTotal) ] top productos desde una fecha. */
    @Query("SELECT si.product.id, si.product.sku, si.product.name, SUM(CASE WHEN si.sale.docType IN ('NCRE','NABN') THEN -COALESCE(si.stockQuantity, si.quantity) ELSE COALESCE(si.stockQuantity, si.quantity) END), SUM(CASE WHEN si.sale.docType IN ('NCRE','NABN') THEN -si.lineTotal ELSE si.lineTotal END) FROM SaleItem si WHERE si.companyId = :companyId AND si.sale.status <> 'cancelled' AND si.sale.saleDate >= :from GROUP BY si.product.id, si.product.sku, si.product.name ORDER BY SUM(CASE WHEN si.sale.docType IN ('NCRE','NABN') THEN -si.lineTotal ELSE si.lineTotal END) DESC")
    List<Object[]> topProductsSince(Long companyId, Instant from, Pageable pageable);

    /**
     * [ saleId, categoryName, SUM(lineTotal), total de la venta ] por venta y categoría desde una fecha,
     * con las notas de crédito en negativo. La categoría es null en un renglón de texto libre (anticipo,
     * mano de obra) o de un producto sin categoría: con LEFT JOIN, porque también son ventas.
     */
    @Query("SELECT s.id, c.name, SUM(CASE WHEN s.docType IN ('NCRE','NABN') THEN -si.lineTotal ELSE si.lineTotal END), s.signedTotal FROM SaleItem si JOIN si.sale s LEFT JOIN si.product p LEFT JOIN p.category c WHERE si.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from GROUP BY s.id, c.name, s.signedTotal")
    List<Object[]> categorySalesSince(Long companyId, Instant from);

    /**
     * [ saleId, productId, categoryName, SUM(lineTotal), SUM(qty*cost), total de la venta ] por venta y producto
     * (margen), con las notas de crédito en negativo. Un renglón de texto libre no tiene producto: su costo es
     * null, no cero, porque nadie lo registró.
     */
    @Query("SELECT s.id, p.id, c.name, SUM(CASE WHEN s.docType IN ('NCRE','NABN') THEN -si.lineTotal ELSE si.lineTotal END), SUM(CASE WHEN s.docType IN ('NCRE','NABN') THEN -COALESCE(si.stockQuantity, si.quantity) ELSE COALESCE(si.stockQuantity, si.quantity) END * p.cost), s.signedTotal FROM SaleItem si JOIN si.sale s LEFT JOIN si.product p LEFT JOIN p.category c WHERE si.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from GROUP BY s.id, p.id, c.name, s.signedTotal")
    List<Object[]> categoryMarginSince(Long companyId, Instant from);
}
