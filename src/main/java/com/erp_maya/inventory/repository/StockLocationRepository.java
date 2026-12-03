package com.erp_maya.inventory.repository;

import com.erp_maya.inventory.domain.StockLocation;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface StockLocationRepository extends JpaRepository<StockLocation, Long> {

    Optional<StockLocation> findByIdAndCompanyId(Long id, Long companyId);

    @Query("SELECT l FROM StockLocation l JOIN FETCH l.branch WHERE l.companyId = :companyId ORDER BY l.branch.name, l.name")
    List<StockLocation> todas(Long companyId);

    /** El consultorio ligado a un recurso de la agenda de Salud (activo). */
    @Query("SELECT l FROM StockLocation l JOIN FETCH l.branch WHERE l.companyId = :companyId "
            + "AND l.saludResourceId = :resourceId AND l.active = true ORDER BY l.id")
    List<StockLocation> deRecurso(Long companyId, Long resourceId);

    boolean existsByCompanyIdAndBranchIdAndName(Long companyId, Long branchId, String name);
}
