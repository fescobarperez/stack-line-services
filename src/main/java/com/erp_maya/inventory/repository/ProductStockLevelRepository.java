package com.erp_maya.inventory.repository;

import com.erp_maya.inventory.domain.ProductStockLevel;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;

@Repository
public interface ProductStockLevelRepository extends JpaRepository<ProductStockLevel, Long> {

    List<ProductStockLevel> findByCompanyId(Long companyId);

    List<ProductStockLevel> findByCompanyIdAndProductId(Long companyId, Long productId);
}
