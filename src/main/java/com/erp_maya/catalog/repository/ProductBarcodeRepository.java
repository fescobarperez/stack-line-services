package com.erp_maya.catalog.repository;

import com.erp_maya.catalog.domain.ProductBarcode;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

@Repository
public interface ProductBarcodeRepository extends JpaRepository<ProductBarcode, Long> {

    List<ProductBarcode> findByCompanyIdAndProductIdInOrderById(Long companyId, Collection<Long> productIds);

    List<ProductBarcode> findByCompanyIdAndCodeIgnoreCase(Long companyId, String code);
}
