package com.erp_maya.returns.repository;

import com.erp_maya.returns.domain.CreditNote;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.List;
import java.util.Optional;

@Repository
public interface CreditNoteRepository extends JpaRepository<CreditNote, Long> {

    @Query(value = "SELECT n FROM CreditNote n WHERE n.companyId = :companyId ORDER BY n.returnDate DESC, n.id DESC",
            countQuery = "SELECT COUNT(n) FROM CreditNote n WHERE n.companyId = :companyId")
    Page<CreditNote> recientes(Long companyId, Pageable pageable);

    Optional<CreditNote> findByIdAndCompanyId(Long id, Long companyId);

    /** Las notas de crédito de una venta: lo que ya se devolvió de ella. */
    List<CreditNote> findByCompanyIdAndSaleId(Long companyId, Long saleId);

    /** La nota que emitió un documento NCRE. */
    Optional<CreditNote> findByCompanyIdAndDocumentId(Long companyId, Long documentId);
}
