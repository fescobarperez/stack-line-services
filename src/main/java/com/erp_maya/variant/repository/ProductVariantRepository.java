package com.erp_maya.variant.repository;

import com.erp_maya.variant.domain.ProductVariant;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ProductVariantRepository extends JpaRepository<ProductVariant, Long> {

    /** Con su producto y la categoría de él, que la lista muestra. */
    @Query("SELECT v FROM ProductVariant v JOIN FETCH v.product p LEFT JOIN FETCH p.category WHERE v.companyId = :companyId")
    List<ProductVariant> findByCompanyId(Long companyId);

    List<ProductVariant> findByCompanyIdAndProductId(Long companyId, Long productId);

    Optional<ProductVariant> findByIdAndCompanyId(Long id, Long companyId);
}
