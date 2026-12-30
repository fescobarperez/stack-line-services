package com.erp_maya.invoice.repository;

import com.erp_maya.invoice.domain.InvoiceDesignVersion;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface InvoiceDesignVersionRepository extends JpaRepository<InvoiceDesignVersion, Long> {

    Optional<InvoiceDesignVersion> findFirstByDesignIdOrderByVersionDesc(Long designId);

    /** La última de cada diseño publicado. */
    @Query("SELECT v FROM InvoiceDesignVersion v WHERE v.version = "
            + "(SELECT max(w.version) FROM InvoiceDesignVersion w WHERE w.designId = v.designId)")
    List<InvoiceDesignVersion> findLatest();
}
