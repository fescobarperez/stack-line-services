package com.erp_maya.invoice.repository;

import com.erp_maya.invoice.domain.CompanyInvoiceLogo;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.Optional;

@Repository
public interface CompanyInvoiceLogoRepository extends JpaRepository<CompanyInvoiceLogo, Long> {

    Optional<CompanyInvoiceLogo> findByCompanyIdAndSourceUrl(Long companyId, String sourceUrl);
}
