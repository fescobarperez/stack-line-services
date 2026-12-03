package com.erp_maya.inventory.repository;

import com.erp_maya.inventory.domain.StockLot;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StockLotRepository extends JpaRepository<StockLot, Long> {

    Optional<StockLot> findByIdAndCompanyId(Long id, Long companyId);

    Optional<StockLot> findByCompanyIdAndProductIdAndCode(Long companyId, Long productId, String code);

    /** Lotes con ese código exacto (sin distinguir mayúsculas), de cualquier producto, tengan o no existencia. */
    @Query("SELECT l FROM StockLot l JOIN FETCH l.product WHERE l.companyId = :companyId "
            + "AND LOWER(l.code) = LOWER(:code) ORDER BY l.id")
    List<StockLot> porCodigo(Long companyId, String code);

    /** Lotes cuyo código contiene el texto (cuando no hay uno exacto). */
    @Query("SELECT l FROM StockLot l JOIN FETCH l.product WHERE l.companyId = :companyId "
            + "AND LOWER(l.code) LIKE LOWER(CONCAT('%', :code, '%')) ORDER BY l.id")
    List<StockLot> porCodigoParecido(Long companyId, String code);
}
