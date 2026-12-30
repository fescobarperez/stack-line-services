package com.erp_maya.invoice.repository;

import com.erp_maya.invoice.domain.InvoiceDesign;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface InvoiceDesignRepository extends JpaRepository<InvoiceDesign, Long> {

    /** Hay uno solo, el de la migración 153. */
    Optional<InvoiceDesign> findByStandardTrue();

    List<InvoiceDesign> findByIdIn(Collection<Long> ids);

    /** Sin mirar mayúsculas, como el índice único. */
    @Query("SELECT d FROM InvoiceDesign d WHERE lower(d.name) = lower(:name)")
    Optional<InvoiceDesign> findByNameIgnoringCase(String name);
}
