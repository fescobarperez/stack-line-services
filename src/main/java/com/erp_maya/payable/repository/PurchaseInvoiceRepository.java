package com.erp_maya.payable.repository;

import com.erp_maya.payable.domain.PurchaseInvoice;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.Optional;

@Repository
public interface PurchaseInvoiceRepository extends JpaRepository<PurchaseInvoice, Long> {

    /** Las más recientes primero, ya con su proveedor y su orden: una sola consulta por página. */
    @Query(value = "SELECT i FROM PurchaseInvoice i JOIN FETCH i.supplier LEFT JOIN FETCH i.purchaseOrder "
            + "WHERE i.companyId = :companyId ORDER BY i.invoiceDate DESC, i.id DESC",
           countQuery = "SELECT COUNT(i) FROM PurchaseInvoice i WHERE i.companyId = :companyId")
    Page<PurchaseInvoice> recientes(Long companyId, Pageable pageable);

    Optional<PurchaseInvoice> findByIdAndCompanyId(Long id, Long companyId);

    java.util.List<PurchaseInvoice> findByCompanyIdAndProjectId(Long companyId, Long projectId);

    /** El número de factura es único por proveedor: así se detecta una factura ya registrada. */
    Optional<PurchaseInvoice> findByCompanyIdAndSupplierIdAndDocNumber(Long companyId, Long supplierId, String docNumber);

    /**
     * Lo ordenado y lo ya facturado de cada orden vigente, contando solo lo que
     * lleva existencias: es lo que pasa por la cuenta puente. Una factura anterior
     * a la 125 no guardó su reparto: cuenta por su base completa.
     *
     * @param orderId una sola orden, o nulo para todas
     */
    @Query("""
            SELECT new com.erp_maya.payable.dto.OrderBalance(o.id, o.docNumber, s.id, s.name, o.projectId, o.orderDate,
                SUM(i.qtyOrdered * i.unitCost),
                (SELECT COALESCE(SUM(COALESCE(f.merchandiseAmount, f.subtotal, f.amount)), 0)
                 FROM PurchaseInvoice f WHERE f.purchaseOrder.id = o.id))
            FROM PurchaseOrder o JOIN o.items i JOIN i.product p LEFT JOIN o.supplier s
            WHERE o.companyId = :companyId AND (:orderId IS NULL OR o.id = :orderId)
              AND o.status <> 'cancelled' AND (p.tracksStock IS NULL OR p.tracksStock = TRUE)
            GROUP BY o.id, o.docNumber, s.id, s.name, o.projectId, o.orderDate
            ORDER BY o.orderDate DESC, o.id DESC""")
    java.util.List<com.erp_maya.payable.dto.OrderBalance> orderBalances(Long companyId, @Nullable Long orderId);
}
