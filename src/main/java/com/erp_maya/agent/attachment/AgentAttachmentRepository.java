package com.erp_maya.agent.attachment;

import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;

@Repository
public interface AgentAttachmentRepository extends JpaRepository<AgentAttachment, Long> {

    Optional<AgentAttachment> findByIdAndCompanyId(Long id, Long companyId);

    Optional<AgentAttachment> findFirstByCompanyIdAndPurchaseInvoiceId(Long companyId, Long purchaseInvoiceId);

    /** Borra los adjuntos que nadie usó y ya vencieron (de todas las empresas). */
    @Query(value = "DELETE FROM agent_attachments WHERE expires_at IS NOT NULL AND expires_at <= :ahora", nativeQuery = true)
    int deleteExpired(Instant ahora);
}
