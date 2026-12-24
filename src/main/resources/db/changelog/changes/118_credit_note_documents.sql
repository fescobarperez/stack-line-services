--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- La nota de crédito de Devoluciones pasa a ser un documento de verdad.
--
-- Hasta ahora `credit_notes` era una lista aparte: nadie más la leía, así que
-- una devolución no bajaba el IVA ni lo que debe el cliente, no generaba
-- partida y no salía de caja. Ahora cada nota emite su documento NCRE en
-- `sales` —donde ya lo suman con su signo el saldo del cliente, los reportes,
-- los proyectos y el DTE— y `credit_notes` guarda lo propio de la devolución.
--
-- Las notas anteriores quedan como están, sin documento: registrarles ahora
-- una partida cambiaría meses que pudieron cerrarse.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:118-credit-note-document
--comment: El documento NCRE que emitió cada nota. Nulo en las anteriores.
ALTER TABLE credit_notes ADD COLUMN document_id BIGINT REFERENCES sales (id);
CREATE UNIQUE INDEX uq_credit_notes_document ON credit_notes (document_id) WHERE document_id IS NOT NULL;
COMMENT ON COLUMN credit_notes.document_id IS
    'Documento NCRE (sales) que emitió la nota. Nulo: nota anterior a la 118, sin partida ni efecto en saldos.';
--rollback DROP INDEX uq_credit_notes_document; ALTER TABLE credit_notes DROP COLUMN document_id;

--changeset erp_maya:118-sale-item-related
--comment: El renglón de la factura que devuelve un renglón de nota de crédito, para saber cuánto queda por devolver.
ALTER TABLE sale_items ADD COLUMN related_item_id BIGINT REFERENCES sale_items (id);
CREATE INDEX ix_sale_items_related ON sale_items (related_item_id) WHERE related_item_id IS NOT NULL;
COMMENT ON COLUMN sale_items.related_item_id IS
    'En una nota de crédito, el renglón de la venta original que se devuelve.';
--rollback DROP INDEX ix_sale_items_related; ALTER TABLE sale_items DROP COLUMN related_item_id;

--changeset erp_maya:118-credit-note-templates
--comment: Plantillas y asociaciones por defecto de la nota de crédito, para las empresas que ya existen. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates (Java).
INSERT INTO journal_templates (company_id, use_case, name, description)
SELECT c.id, v.use_case, v.name, v.description
FROM companies c
CROSS JOIN (VALUES
    ('pos.nota_credito.contado', 'Nota de crédito con devolución de dinero', 'Sale el dinero que se le devuelve al cliente y bajan el ingreso y el IVA.'),
    ('pos.nota_credito.credito', 'Nota de crédito a la cuenta del cliente', 'Baja lo que debe el cliente, el ingreso y el IVA.')
) AS v(use_case, name, description)
WHERE NOT EXISTS (
    SELECT 1 FROM journal_templates t WHERE t.company_id = c.id AND t.use_case = v.use_case);

INSERT INTO journal_template_lines (template_id, position, side, account_id, uses_document_account, amounts, description, use_cost_center)
SELECT t.id, v.pos, v.side, s.setting_value::bigint, v.doc, v.amounts, v.descr, v.cc
FROM journal_templates t
JOIN (VALUES
    ('pos.nota_credito.contado', 1, 'debit',  'posting.revenue',     FALSE, 'base',  'Devolución ingresos {ref}', TRUE),
    ('pos.nota_credito.contado', 2, 'debit',  'posting.tax_payable', FALSE, 'iva',   'Devolución IVA {ref}',      TRUE),
    ('pos.nota_credito.contado', 3, 'credit', 'posting.cash',        FALSE, 'total', '{descripcion}',             TRUE),
    ('pos.nota_credito.credito', 1, 'debit',  'posting.revenue',     FALSE, 'base',  'Devolución ingresos {ref}', TRUE),
    ('pos.nota_credito.credito', 2, 'debit',  'posting.tax_payable', FALSE, 'iva',   'Devolución IVA {ref}',      TRUE),
    ('pos.nota_credito.credito', 3, 'credit', 'posting.receivable',  FALSE, 'total', '{descripcion}',             TRUE)
) AS v(use_case, pos, side, clave, doc, amounts, descr, cc) ON v.use_case = t.use_case
JOIN company_settings s ON s.company_id = t.company_id AND s.setting_key = v.clave
WHERE NOT EXISTS (SELECT 1 FROM journal_template_lines l WHERE l.template_id = t.id);

INSERT INTO posting_rules (company_id, use_case, template_id)
SELECT t.company_id, t.use_case, t.id
FROM journal_templates t
WHERE t.use_case IN ('pos.nota_credito.contado', 'pos.nota_credito.credito')
  AND EXISTS (SELECT 1 FROM journal_template_lines l WHERE l.template_id = t.id)
  AND NOT EXISTS (
      SELECT 1 FROM posting_rules r WHERE r.company_id = t.company_id AND r.use_case = t.use_case);
--rollback DELETE FROM posting_rules WHERE use_case LIKE 'pos.nota_credito.%'; DELETE FROM journal_template_lines WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case LIKE 'pos.nota_credito.%'); DELETE FROM journal_templates WHERE use_case LIKE 'pos.nota_credito.%';
