package com.erp_maya.notification.repository;

import com.erp_maya.purchasing.domain.PurchaseOrder;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;

/** Órdenes de compra abiertas (para notificaciones). */
@Repository
public interface NotifPurchaseRepository extends JpaRepository<PurchaseOrder, Long> {

    /**
     * Id, documento, proveedor, estado y fecha. LEFT JOIN: con `po.supplier.name`
     * a secas las órdenes sin proveedor quedaban fuera.
     */
    @Query("SELECT po.id, po.docNumber, s.name, po.status, po.orderDate FROM PurchaseOrder po LEFT JOIN po.supplier s "
            + "WHERE po.companyId = :companyId AND po.status IN ('pending', 'partial') ORDER BY po.orderDate")
    List<Object[]> abiertas(Long companyId);
}
