package com.erp_maya.catalog.repository;

import com.erp_maya.catalog.domain.ProductLoad;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductLoadRepository extends JpaRepository<ProductLoad, Long> {

    Optional<ProductLoad> findByIdAndCompanyId(Long id, Long companyId);

    /** Las últimas, para retomar la que se cortó o ver qué se cargó. */
    List<ProductLoad> findTop10ByCompanyIdOrderByIdDesc(Long companyId);

    /** Aparta la carga: dos pestañas que guardan la misma van una después de la otra. */
    @Query(value = "SELECT id FROM product_loads WHERE id = :id AND company_id = :companyId FOR UPDATE", nativeQuery = true)
    Optional<Long> lockFor(Long id, Long companyId);
}
