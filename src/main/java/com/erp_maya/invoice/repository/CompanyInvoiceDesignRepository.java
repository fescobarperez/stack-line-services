package com.erp_maya.invoice.repository;

import com.erp_maya.invoice.domain.CompanyInvoiceDesign;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CompanyInvoiceDesignRepository extends JpaRepository<CompanyInvoiceDesign, Long> {

    List<CompanyInvoiceDesign> findByCompanyId(Long companyId);

    Optional<CompanyInvoiceDesign> findByCompanyIdAndDesignId(Long companyId, Long designId);

    long countByDesignId(Long designId);

    long countByDesignIdAndCompanyIdNotEqual(Long designId, Long companyId);
}
