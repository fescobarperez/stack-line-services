package com.erp_maya.inventory.repository;

import com.erp_maya.inventory.domain.StockMovement;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.time.Instant;
import java.util.Collection;
import java.util.List;

@Repository
public interface StockMovementRepository extends JpaRepository<StockMovement, Long> {

    Page<StockMovement> findByCompanyIdOrderByCreatedAtDescAndIdDesc(Long companyId, Pageable pageable);

    Page<StockMovement> findByCompanyIdAndProductIdOrderByCreatedAtDescAndIdDesc(
            Long companyId, Long productId, Pageable pageable);

    /** Los de un lapso: desde `desde` (incluido) hasta `hasta` (sin incluir). */
    Page<StockMovement> findByCompanyIdAndCreatedAtGreaterThanEqualsAndCreatedAtLessThanOrderByCreatedAtDescAndIdDesc(
            Long companyId, Instant desde, Instant hasta, Pageable pageable);

    Page<StockMovement> findByCompanyIdAndProductIdAndCreatedAtGreaterThanEqualsAndCreatedAtLessThanOrderByCreatedAtDescAndIdDesc(
            Long companyId, Long productId, Instant desde, Instant hasta, Pageable pageable);

    /**
     * Los movimientos de un producto en una sucursal con ciertas referencias,
     * con su lote. Sirve para devolver existencias al lote del que salieron
     * (anulación, nota de crédito, recepción de un traslado).
     */
    @Query("SELECT m FROM StockMovement m LEFT JOIN FETCH m.lot "
            + "WHERE m.companyId = :companyId AND m.product.id = :productId AND m.branch.id = :branchId "
            + "AND m.refType = :refType AND m.refId IN (:refIds) ORDER BY m.id")
    List<StockMovement> porReferencia(Long companyId, Long productId, Long branchId,
                                      String refType, Collection<String> refIds);

    /**
     * Todo lo que se movió con una referencia (p. ej. los insumos de una cita,
     * «CITA-15»), con su producto, sucursal, lote y ubicación.
     */
    @Query("SELECT m FROM StockMovement m JOIN FETCH m.product JOIN FETCH m.branch LEFT JOIN FETCH m.lot "
            + "LEFT JOIN FETCH m.location WHERE m.companyId = :companyId AND m.refType = :refType "
            + "AND m.refId = :refId ORDER BY m.id")
    List<StockMovement> deReferencia(Long companyId, String refType, String refId);

    /** Ciertos movimientos por su id, con su producto, sucursal, lote y ubicación. */
    @Query("SELECT m FROM StockMovement m JOIN FETCH m.product JOIN FETCH m.branch LEFT JOIN FETCH m.lot "
            + "LEFT JOIN FETCH m.location WHERE m.companyId = :companyId AND m.id IN (:ids)")
    List<StockMovement> porId(Long companyId, Collection<Long> ids);

    /** La traza de un lote: todo lo que entró y salió de él, lo más reciente primero. */
    @Query("SELECT m FROM StockMovement m JOIN FETCH m.product JOIN FETCH m.branch LEFT JOIN FETCH m.user LEFT JOIN FETCH m.location "
            + "WHERE m.companyId = :companyId AND m.lot.id = :lotId ORDER BY m.createdAt DESC, m.id DESC")
    List<StockMovement> trazaDelLote(Long companyId, Long lotId);

    /** Los movimientos de ciertos tipos desde un instante, de ciertos productos (consumo reciente). */
    @Query("SELECT m FROM StockMovement m JOIN FETCH m.product JOIN FETCH m.branch LEFT JOIN FETCH m.location "
            + "WHERE m.companyId = :companyId AND m.createdAt >= :desde AND m.movementType IN (:tipos) "
            + "AND m.product.id IN (:productIds)")
    List<StockMovement> desde(Long companyId, java.time.Instant desde, Collection<String> tipos,
                              Collection<Long> productIds);
}
