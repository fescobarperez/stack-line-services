package com.erp_maya.catalog.repository;

import com.erp_maya.catalog.domain.ProductSaleUnit;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface ProductSaleUnitRepository extends JpaRepository<ProductSaleUnit, Long> {

    List<ProductSaleUnit> findByCompanyIdAndProductIdInOrderById(Long companyId, Collection<Long> productIds);

    Optional<ProductSaleUnit> findByIdAndCompanyId(Long id, Long companyId);

    /** De esas unidades, las que ya salieron en alguna venta: no se pueden borrar. */
    @Query("SELECT DISTINCT i.saleUnitId FROM SaleItem i WHERE i.saleUnitId IN (:ids)")
    List<Long> usadas(Collection<Long> ids);
}
