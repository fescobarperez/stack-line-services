package com.erp_maya.receivable.repository;

import com.erp_maya.receivable.domain.Payment;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.List;
import java.util.Optional;

@Repository
public interface PaymentRepository extends JpaRepository<Payment, Long> {

    Page<Payment> findByCompanyIdOrderByPaymentDateDescAndIdDesc(Long companyId, Pageable pageable);

    List<Payment> findByCompanyIdAndClientId(Long companyId, Long clientId);

    /** Una venta con abonos no se anula: el dinero ya entró contra ella. */
    boolean existsBySaleIdAndCompanyId(Long saleId, Long companyId);

    /** Cobros imputados a un proyecto: adelantos, avances o liquidación. */
    List<Payment> findByCompanyIdAndProjectIdOrderByPaymentDateDesc(Long companyId, Long projectId);

    /** Cobros imputados a una cotización (modelo cotización-céntrico). */
    List<Payment> findByCompanyIdAndQuoteIdOrderByPaymentDateDesc(Long companyId, Long quoteId);

    Optional<Payment> findByIdAndCompanyId(Long id, Long companyId);

    /**
     * [ clientId, SUM(amount) ] abonos SIN documento: anticipos y pagos a cuenta.
     * La antigüedad de saldos solo veía los aplicados, así que un anticipo no
     * bajaba nada ahí mientras el saldo del cliente sí lo restaba. Con esto los
     * dos números vuelven a cuadrar.
     */
    @Query("SELECT p.client.id, p.client.name, SUM(p.amount) FROM Payment p WHERE p.companyId = :companyId AND p.sale.id IS NULL GROUP BY p.client.id, p.client.name")
    List<Object[]> unappliedByClient(Long companyId);

    /** Lo cobrado de un proyecto: a cuenta de él o a una de sus facturas. */
    @Query("SELECT COALESCE(SUM(p.amount), 0) FROM Payment p LEFT JOIN p.sale s WHERE p.companyId = :companyId "
            + "AND (p.projectId = :projectId OR s.projectId = :projectId)")
    java.math.BigDecimal paidForProject(Long companyId, Long projectId);

    /** Lo abonado a una venta. */
    @Query("SELECT COALESCE(SUM(p.amount), 0) FROM Payment p WHERE p.companyId = :companyId AND p.sale.id = :saleId")
    java.math.BigDecimal paidForSale(Long companyId, Long saleId);

    /** [ saleId, SUM(amount), clientId, clientName ] abonos agrupados por venta (para calcular el saldo por documento). */
    @Query("SELECT p.sale.id, SUM(p.amount), p.client.id, p.client.name FROM Payment p WHERE p.companyId = :companyId AND p.sale.id IS NOT NULL GROUP BY p.sale.id, p.client.id, p.client.name")
    List<Object[]> paidBySale(Long companyId);
}
