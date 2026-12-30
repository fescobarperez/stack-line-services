package com.erp_maya.dashboard.repository;

import com.erp_maya.pos.domain.Sale;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Pageable;

import java.time.Instant;
import java.util.List;

/** Agregaciones del dashboard sobre ventas. */
@Repository
public interface DashboardSaleRepository extends JpaRepository<Sale, Long> {

    /** [ SUM(total), COUNT ] de las ventas desde una fecha. Las notas de crédito restan del total y no cuentan como venta. */
    @Query("SELECT COALESCE(SUM(s.signedTotal), 0), COUNT(CASE WHEN s.docType IN ('NCRE','NABN') THEN NULL ELSE s.id END) FROM Sale s WHERE s.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from")
    List<Object[]> totalsSince(Long companyId, Instant from);

    /** [ saleDate, total ] de las ventas desde una fecha (para la serie diaria). */
    @Query("SELECT s.saleDate, s.signedTotal FROM Sale s WHERE s.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from ORDER BY s.saleDate")
    List<Object[]> amountsSince(Long companyId, Instant from);

    /** [ branchId, branchName, SUM(total) ] agrupado por sucursal desde una fecha. */
    @Query("SELECT s.branch.id, s.branch.name, SUM(s.signedTotal) FROM Sale s WHERE s.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from GROUP BY s.branch.id, s.branch.name ORDER BY SUM(s.signedTotal) DESC")
    List<Object[]> branchSalesSince(Long companyId, Instant from);

    /**
     * [ el número que conoce el cliente, saleDate, branchName, paymentMethod, total, estado de su último DTE ] de las
     * ventas más recientes. El estado es null si la venta no tiene DTE.
     */
    @Query("SELECT COALESCE(s.fiscalNumber, s.docNumber), s.saleDate, s.branch.name, s.paymentMethod, s.signedTotal, "
         + "(SELECT f.status FROM FelDocument f WHERE f.id = (SELECT MAX(g.id) FROM FelDocument g WHERE g.sale.id = s.id)) "
         + "FROM Sale s WHERE s.companyId = :companyId AND s.status <> 'cancelled' ORDER BY s.saleDate DESC")
    List<Object[]> recentTickets(Long companyId, Pageable pageable);

    /** [ branchId, branchName, COUNT, SUM(total) ] por sucursal desde una fecha (reporte de ventas). */
    @Query("SELECT s.branch.id, s.branch.name, COUNT(CASE WHEN s.docType IN ('NCRE','NABN') THEN NULL ELSE s.id END), SUM(s.signedTotal) FROM Sale s WHERE s.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from GROUP BY s.branch.id, s.branch.name ORDER BY SUM(s.signedTotal) DESC")
    List<Object[]> branchSalesWithCountSince(Long companyId, Instant from);

    /** [ paymentMethod, SUM(total) ] por método de pago desde una fecha. */
    @Query("SELECT s.paymentMethod, SUM(s.signedTotal) FROM Sale s WHERE s.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from GROUP BY s.paymentMethod ORDER BY SUM(s.signedTotal) DESC")
    List<Object[]> paymentBreakdownSince(Long companyId, Instant from);

    /**
     * [ id, el número que conoce el cliente, docType, saleDate, nit, cliente, subtotal, tax, signedTotal,
     *   paymentMethod, status ] de cada venta del período, la mas reciente primero.
     * LEFT JOIN porque el consumidor final no lleva cliente asociado.
     */
    @Query("SELECT s.id, COALESCE(s.fiscalNumber, s.docNumber), s.docType, s.saleDate, c.nit, c.name, s.subtotal, s.tax, "
         + "s.signedTotal, s.paymentMethod, s.status FROM Sale s LEFT JOIN s.client c "
         + "WHERE s.companyId = :companyId AND s.status <> 'cancelled' AND s.saleDate >= :from ORDER BY s.saleDate DESC")
    List<Object[]> salesDetailSince(Long companyId, Instant from);
}
