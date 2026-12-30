package com.erp_maya.invoice.repository;

import com.erp_maya.invoice.domain.CompanyInvoiceAssignment;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CompanyInvoiceAssignmentRepository extends JpaRepository<CompanyInvoiceAssignment, Long> {

    List<CompanyInvoiceAssignment> findByCompanyId(Long companyId);

    Optional<CompanyInvoiceAssignment> findByCompanyIdAndArea(Long companyId, String area);

    List<CompanyInvoiceAssignment> findByCompanyIdAndDesignIdIsNotNull(Long companyId);
}
