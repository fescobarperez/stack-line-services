package com.erp_maya.invoice.repository;

import com.erp_maya.invoice.domain.CompanyInvoiceLook;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface CompanyInvoiceLookRepository extends JpaRepository<CompanyInvoiceLook, Long> {

    List<CompanyInvoiceLook> findByCompanyIdAndDesignVersionId(Long companyId, Long designVersionId);

    @Query("SELECT l FROM CompanyInvoiceLook l, Sale s WHERE l.id = s.invoiceLookId AND s.id = :saleId AND s.companyId = :companyId")
    Optional<CompanyInvoiceLook> findBySale(Long saleId, Long companyId);
}
