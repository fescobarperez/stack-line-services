package com.erp_maya.returns.repository;

import com.erp_maya.returns.domain.CreditNote;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.List;
import java.util.Optional;

@Repository
public interface CreditNoteRepository extends JpaRepository<CreditNote, Long> {

    @Query(value = "SELECT n FROM CreditNote n LEFT JOIN FETCH n.document LEFT JOIN FETCH n.sale "
            + "WHERE n.companyId = :companyId ORDER BY n.returnDate DESC, n.id DESC",
            countQuery = "SELECT COUNT(n) FROM CreditNote n WHERE n.companyId = :companyId")
    Page<CreditNote> recientes(Long companyId, Pageable pageable);

    Optional<CreditNote> findByIdAndCompanyId(Long id, Long companyId);

    /** Las notas de crédito de una venta: lo que ya se devolvió de ella. */
    List<CreditNote> findByCompanyIdAndSaleId(Long companyId, Long saleId);

    /** Cómo va el DTE de la nota que emitió un documento NCRE. */
    @Query("UPDATE CreditNote n SET n.felStatus = :estado, n.felUuid = :uuid, n.felError = :error "
            + "WHERE n.companyId = :companyId AND n.document.id = :documentId")
    int updateFel(Long companyId, Long documentId, String estado, @Nullable String uuid, @Nullable String error);

    /** La nota que emitió un documento NCRE. */
    Optional<CreditNote> findByCompanyIdAndDocumentId(Long companyId, Long documentId);
}
