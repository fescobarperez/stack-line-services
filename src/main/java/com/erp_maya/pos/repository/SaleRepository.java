package com.erp_maya.pos.repository;

import com.erp_maya.pos.domain.Sale;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.Optional;

@Repository
public interface SaleRepository extends JpaRepository<Sale, Long> {

    Page<Sale> findByCompanyIdOrderBySaleDateDescAndIdDesc(Long companyId, Pageable pageable);

    Optional<Sale> findByIdAndCompanyId(Long id, Long companyId);

    /** Notas de crédito vigentes que apuntan a una venta. */
    boolean existsByCompanyIdAndRelatedSaleIdAndStatusNot(Long companyId, Long relatedSaleId, String status);

    /** Los documentos vigentes que modifican una venta: sus notas de crédito y de débito. */
    List<Sale> findByCompanyIdAndRelatedSaleIdAndStatusNot(Long companyId, Long relatedSaleId, String status);

    /** Bloquea la venta hasta que termine la transacción: la usa quien le emite una nota de crédito. */
    @Query(value = "SELECT id FROM sales WHERE company_id = :companyId AND id = :id FOR UPDATE", nativeQuery = true)
    Optional<Long> lockFor(Long companyId, Long id);

    /** ¿El miembro ya hizo otra compra que le dio puntos desde esa fecha? (bono de la primera del mes) */
    @Query("SELECT COUNT(s) > 0 FROM Sale s WHERE s.loyaltyAccountId = :cuenta AND s.id <> :venta "
            + "AND s.saleDate >= :desde AND s.loyaltyPointsEarned > 0 AND s.status <> 'cancelled' "
            + "AND s.docType NOT IN ('NCRE','NABN')")
    boolean comproEntre(Long cuenta, Long venta, Instant desde);

    default boolean comproDesde(Long cuenta, Long venta, LocalDate dia) {
        return comproEntre(cuenta, venta, dia.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    /** Fecha de la última compra vigente del miembro, sin contar `excepto`. */
    @Query("SELECT MAX(s.saleDate) FROM Sale s WHERE s.loyaltyAccountId = :cuenta AND s.id <> :excepto "
            + "AND s.status <> 'cancelled' AND s.docType NOT IN ('NCRE','NABN')")
    Optional<Instant> momentoUltimaCompra(Long cuenta, Long excepto);

    default Optional<LocalDate> ultimaCompra(Long cuenta, Long excepto) {
        return momentoUltimaCompra(cuenta, excepto).map(i -> i.atZone(ZoneId.systemDefault()).toLocalDate());
    }

    /** La SAT ya le dio serie y número ({@link Sale#visibleNumber()}). */
    @Query(value = "UPDATE sales SET fiscal_number = :numero WHERE id = :id", nativeQuery = true)
    void certificada(Long id, String numero);

    /** Facturas vigentes que admiten nota de crédito, buscadas por número (el de la SAT o el correlativo), cliente o NIT. */
    @Query("SELECT s FROM Sale s LEFT JOIN FETCH s.client c WHERE s.companyId = :companyId AND s.status <> 'cancelled' "
            + "AND s.docType NOT IN ('NCRE','NDEB','NABN','RECI') AND s.total > 0 "
            + "AND (LOWER(s.docNumber) LIKE :q OR LOWER(s.fiscalNumber) LIKE :q OR LOWER(c.name) LIKE :q OR LOWER(c.nit) LIKE :q) ORDER BY s.id DESC")
    List<Sale> acreditables(Long companyId, String q, Pageable pageable);

    /** Lo facturado al crédito de un proyecto, menos sus notas a la cuenta del cliente. */
    @Query("SELECT COALESCE(SUM(s.signedTotal), 0) FROM Sale s WHERE s.companyId = :companyId "
            + "AND s.projectId = :projectId AND s.credit = TRUE AND s.status <> 'cancelled'")
    java.math.BigDecimal creditForProject(Long companyId, Long projectId);

    /** Ventas emitidas contra un proyecto: base del facturado. */
    java.util.List<Sale> findByCompanyIdAndProjectId(Long companyId, Long projectId);

    /** Ventas del turno, de la más reciente a la más antigua. */
    List<Sale> findByCompanyIdAndCashRegisterIdOrderByIdDesc(Long companyId, Long cashRegisterId);

    long countByCompanyIdAndCashRegisterId(Long companyId, Long cashRegisterId);
}