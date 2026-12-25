--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Prospectos: a qué cliente se convirtió cada uno. Los guardaban TINO y el
-- formulario web, pero no había pantalla donde atenderlos.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:123-lead-client
--comment: El cliente en que se convirtió el prospecto.
ALTER TABLE leads ADD COLUMN client_id BIGINT REFERENCES clients (id);
CREATE INDEX ix_leads_client ON leads (client_id) WHERE client_id IS NOT NULL;
--rollback DROP INDEX ix_leads_client; ALTER TABLE leads DROP COLUMN client_id;
