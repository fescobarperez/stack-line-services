package com.erp_maya.inventory.repository;

import com.erp_maya.inventory.domain.ProductStock;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductStockRepository extends JpaRepository<ProductStock, Long> {

    List<ProductStock> findByCompanyId(Long companyId);

    List<ProductStock> findByCompanyIdAndBranchId(Long companyId, Long branchId);

    List<ProductStock> findByCompanyIdAndProductId(Long companyId, Long productId);

    /** La fila (producto, sucursal, lote) de la bodega de la sucursal. */
    Optional<ProductStock> findByCompanyIdAndProductIdAndBranchIdAndLocationIsNullAndBatch(
            Long companyId, Long productId, Long branchId, String batch);

    /** La fila (producto, sucursal, lote) de un consultorio u otra ubicación. */
    Optional<ProductStock> findByCompanyIdAndProductIdAndBranchIdAndLocationIdAndBatch(
            Long companyId, Long productId, Long branchId, Long locationId, String batch);

    /** Todas las filas (lotes y ubicaciones) de un producto en una sucursal, con lote y ubicación cargados. */
    @Query("SELECT ps FROM ProductStock ps LEFT JOIN FETCH ps.lot LEFT JOIN FETCH ps.location "
            + "WHERE ps.companyId = :companyId AND ps.product.id = :productId AND ps.branch.id = :branchId")
    List<ProductStock> filasDe(Long companyId, Long productId, Long branchId);

    /** Saldos por lote con existencia, para la pestaña de lotes y vencimientos. */
    @Query("SELECT ps FROM ProductStock ps JOIN FETCH ps.lot l JOIN FETCH ps.product JOIN FETCH ps.branch "
            + "LEFT JOIN FETCH ps.location WHERE ps.companyId = :companyId AND ps.quantity <> 0")
    List<ProductStock> saldosPorLote(Long companyId);

    /** Todo saldo distinto de cero, con producto, sucursal, lote y ubicación: la base de las alertas. */
    @Query("SELECT ps FROM ProductStock ps JOIN FETCH ps.product JOIN FETCH ps.branch "
            + "LEFT JOIN FETCH ps.lot LEFT JOIN FETCH ps.location WHERE ps.companyId = :companyId AND ps.quantity <> 0")
    List<ProductStock> saldos(Long companyId);

    /** [ productId, cantidad ]: todo lo que hay de esos productos, en cualquier sucursal, ubicación y lote. */
    @Query("SELECT ps.product.id, SUM(ps.quantity) FROM ProductStock ps "
            + "WHERE ps.companyId = :companyId AND ps.product.id IN (:productIds) GROUP BY ps.product.id")
    List<Object[]> totales(Long companyId, java.util.Collection<Long> productIds);

    /** Dónde está un lote: una fila por sucursal y ubicación. */
    @Query("SELECT ps FROM ProductStock ps JOIN FETCH ps.branch LEFT JOIN FETCH ps.location "
            + "WHERE ps.companyId = :companyId AND ps.lot.id = :lotId")
    List<ProductStock> filasDelLote(Long companyId, Long lotId);

    /** ¿Queda algo en una ubicación? Para no desactivarla con existencias. */
    @Query("SELECT COUNT(ps) > 0 FROM ProductStock ps WHERE ps.companyId = :companyId "
            + "AND ps.location.id = :locationId AND ps.quantity <> 0")
    boolean conExistencias(Long companyId, Long locationId);

    /**
     * [ productId, sucursalId, cantidad ] que se puede vender de esos productos: lo de
     * la bodega de cada sucursal, sin lotes vencidos, en cuarentena ni retirados, que
     * es lo que una venta podría tomar.
     */
    @Query("SELECT ps.product.id, ps.branch.id, SUM(ps.quantity) FROM ProductStock ps LEFT JOIN ps.lot l "
            + "WHERE ps.companyId = :companyId AND ps.product.id IN (:productIds) AND ps.location IS NULL "
            + "AND (l IS NULL OR (l.status = 'activo' AND (l.expiry IS NULL OR l.expiry >= :hoy))) "
            + "GROUP BY ps.product.id, ps.branch.id")
    List<Object[]> vendiblesPorSucursal(Long companyId, java.util.Collection<Long> productIds, java.time.LocalDate hoy);
}
