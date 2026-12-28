--liquibase formatted sql

--changeset erp_maya:134-quote-converted-at
--comment: Cuándo se convirtió la cotización en venta u orden de compra, para contar las de cada mes.
ALTER TABLE quotes ADD COLUMN converted_at TIMESTAMPTZ;
-- Las que ya lo estaban: lo dice su historial, y si no quedó escrito, su último cambio.
UPDATE quotes q
SET converted_at = COALESCE(
    (SELECT max(h.created_at) FROM quote_history h
     WHERE h.quote_id = q.id AND (h.action LIKE 'Convertida a %' OR h.action = 'Estado → convertida')),
    q.updated_at, q.created_at)
WHERE q.status = 'convertida';
--rollback ALTER TABLE quotes DROP COLUMN converted_at;
