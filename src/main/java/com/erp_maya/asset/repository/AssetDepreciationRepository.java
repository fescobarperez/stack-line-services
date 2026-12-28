package com.erp_maya.asset.repository;

import com.erp_maya.asset.domain.AssetDepreciation;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface AssetDepreciationRepository extends JpaRepository<AssetDepreciation, Long> {

    List<AssetDepreciation> findByCompanyIdAndFixedAssetIdOrderByPeriodDateDesc(Long companyId, Long fixedAssetId);

    List<AssetDepreciation> findByCompanyIdAndPeriodDateBetween(Long companyId, LocalDate desde, LocalDate hasta);
}
