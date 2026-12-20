package com.erp_maya.fel.repository;

import com.erp_maya.fel.domain.CompanyFelSettings;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

@Repository
public interface CompanyFelSettingsRepository extends JpaRepository<CompanyFelSettings, Long> {
}
