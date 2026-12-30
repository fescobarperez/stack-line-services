package com.erp_maya.partner.repository;

import com.erp_maya.partner.domain.Supplier;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.Optional;

@Repository
public interface SupplierRepository extends JpaRepository<Supplier, Long> {

    Page<Supplier> findByCompanyIdOrderByIdAsc(Long companyId, Pageable pageable);

    Page<Supplier> findByCompanyIdAndNameContainsIgnoreCaseOrderByIdAsc(Long companyId, String name, Pageable pageable);

    Optional<Supplier> findByIdAndCompanyId(Long id, Long companyId);

    java.util.List<Supplier> findByCompanyIdAndIdIn(Long companyId, java.util.Collection<Long> ids);

    /** Sin paginar: para resolver nombres en bloque al comparar precios. */
    java.util.List<Supplier> findByCompanyId(Long companyId);
}
