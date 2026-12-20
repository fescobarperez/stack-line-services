package com.erp_maya.audit.service;

import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

/**
 * Escribe en audit_log lo que hizo TINO. Va directo, sin TenantContext: corre
 * en un filtro de respuesta, cuando la petición ya terminó, y la empresa y el
 * usuario salen del token.
 */
@Singleton
public class AgentAuditStore {

    /** Lo que se anota de una escritura hecha vía TINO. */
    public record Entry(Long companyId, @Nullable Long userId, String module, String action, String severity,
                        String description, @Nullable String entityRef, @Nullable String ipAddress,
                        @Nullable String conversation, @Nullable String tool) {}

    private final EntityManager em;

    public AgentAuditStore(EntityManager em) {
        this.em = em;
    }

    /** Transacción propia: la operación ya se confirmó y la bitácora no la puede deshacer. */
    @Transactional(TxType.REQUIRES_NEW)
    public void record(Entry e) {
        em.createNativeQuery("""
                INSERT INTO audit_log
                  (company_id, user_id, occurred_at, module, action, severity, description,
                   entity_ref, ip_address, via_agent, agent_conversation, agent_tool)
                VALUES (?, CAST(? AS BIGINT), now(), ?, ?, ?, ?, ?, ?, true, ?, ?)
                """)
                .setParameter(1, e.companyId())
                .setParameter(2, e.userId())
                .setParameter(3, recortar(e.module(), 40))
                .setParameter(4, recortar(e.action(), 60))
                .setParameter(5, recortar(e.severity(), 20))
                .setParameter(6, e.description())
                .setParameter(7, recortar(e.entityRef(), 60))
                .setParameter(8, recortar(e.ipAddress(), 45))
                .setParameter(9, recortar(e.conversation(), 40))
                .setParameter(10, recortar(e.tool(), 80))
                .executeUpdate();
    }

    private static @Nullable String recortar(@Nullable String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
