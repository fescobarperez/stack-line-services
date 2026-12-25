--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- En qué se usó cada autorización.
--
-- Una aprobación vale para una sola operación, pero nada lo anotaba: la misma
-- servía para dos ventas al crédito, dos facturas del proyecto o dos cargos.
-- Ahora se gasta al registrar la operación y queda en cuál. Si esa se anula,
-- la siguiente pide una nueva.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:124-authorization-use
--comment: Cuándo y en qué documento se gastó la autorización.
ALTER TABLE authorization_requests ADD COLUMN used_at  TIMESTAMPTZ;
ALTER TABLE authorization_requests ADD COLUMN used_for VARCHAR(80);
COMMENT ON COLUMN authorization_requests.used_at IS 'Cuándo respaldó una operación. Nulo si todavía no se ha usado.';
COMMENT ON COLUMN authorization_requests.used_for IS 'El documento que respaldó: la venta o el código del proyecto.';

-- Las que ya respaldaron algo quedan gastadas.
UPDATE authorization_requests r SET used_at = s.sale_date, used_for = s.doc_number
  FROM sales s WHERE s.authorization_id = r.id;
UPDATE authorization_requests r SET used_at = c.created_at, used_for = p.code
  FROM project_costs c JOIN projects p ON p.id = c.project_id
 WHERE c.authorization_id = r.id AND r.used_at IS NULL;
--rollback ALTER TABLE authorization_requests DROP COLUMN used_for; ALTER TABLE authorization_requests DROP COLUMN used_at;
