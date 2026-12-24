package com.erp_maya.fel.repository;

import com.erp_maya.fel.domain.CompanyFelSettings;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

@Repository
public interface CompanyFelSettingsRepository extends JpaRepository<CompanyFelSettings, Long> {

    /** Empresas que usan un certificador, por su código. Las canceladas ya no cuentan: es un estado final. */
    @Query("SELECT COUNT(f) FROM CompanyFelSettings f, Company c "
            + "WHERE c.id = f.companyId AND f.provider = :code AND c.status <> 'cancelled'")
    long countInUse(String code);
}
