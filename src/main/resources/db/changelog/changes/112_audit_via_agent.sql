--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Auditoría de lo que hace TINO.
--
-- TINO opera con el token de la persona (o con el del asistente, con los
-- clientes): sin una marca, en la bitácora su escritura sería idéntica a una
-- hecha a mano. AgentAuditFilter anota cada escritura que llega con la
-- cabecera X-Agent-Service: quién (el usuario del token), qué (módulo,
-- acción, documento), «vía TINO» y la conversación en la que se pidió.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:112-audit-via-agent
--comment: Marca «vía TINO», conversación y herramienta en la bitácora.
ALTER TABLE audit_log ADD COLUMN via_agent BOOLEAN NOT NULL DEFAULT false;
ALTER TABLE audit_log ADD COLUMN agent_conversation VARCHAR(40);
ALTER TABLE audit_log ADD COLUMN agent_tool VARCHAR(80);
CREATE INDEX ix_audit_log_company_occurred ON audit_log (company_id, occurred_at DESC);
--rollback DROP INDEX ix_audit_log_company_occurred;
--rollback ALTER TABLE audit_log DROP COLUMN agent_tool;
--rollback ALTER TABLE audit_log DROP COLUMN agent_conversation;
--rollback ALTER TABLE audit_log DROP COLUMN via_agent;
