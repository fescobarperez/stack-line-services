package com.erp_maya.salud.repository;

import java.util.List;
import com.erp_maya.salud.domain.ChargeGroup;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.Optional;

@Repository
public interface ChargeGroupRepository extends JpaRepository<ChargeGroup, Long> {

    Optional<ChargeGroup> findByIdAndCompanyId(Long id, Long companyId);

    List<ChargeGroup> findByCompanyIdAndSaleId(Long companyId, Long saleId);
}
