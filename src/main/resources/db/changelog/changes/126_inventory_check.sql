--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Cuadre del inventario de la contabilidad con el de la bodega.
--
-- Desde la 125 los dos se mueven igual, pero lo anterior no se contabilizó: la
-- diferencia con la que arrancaron se corrige una vez, con una partida que la
-- empresa revisa y registra en Contabilidad → Cuadre de inventario. Su caso es
-- inventario.cuadre (PostingCase, Java).
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:126-inventory-check-template
--comment: Plantilla y asociación por defecto del cuadre, para las empresas que ya existen. Idempotente.
-- Misma definición que DefaultPostingTemplates (Java). Solo donde existen las dos
-- cuentas: sin plantilla, la pantalla dice qué falta asociar.
CREATE TEMPORARY TABLE tmp_126_lineas (
    use_case VARCHAR(60), pos INTEGER, side VARCHAR(6), clave VARCHAR(80), doc BOOLEAN,
    amounts VARCHAR(200), descr VARCHAR(200), cc BOOLEAN);
INSERT INTO tmp_126_lineas VALUES
    ('inventario.cuadre', 1, 'debit',  'posting.inventory',         FALSE, 'diferencia', '{descripcion}', FALSE),
    ('inventario.cuadre', 2, 'credit', 'posting.retained_earnings', TRUE,  'diferencia', '{descripcion}', FALSE);

INSERT INTO journal_templates (company_id, use_case, name, description)
SELECT c.id, 'inventario.cuadre', 'Cuadre del inventario con la bodega',
       'Iguala el inventario de la contabilidad con lo que vale la bodega, contra la cuenta elegida en el cuadre.'
FROM companies c
WHERE NOT EXISTS (SELECT 1 FROM journal_templates t WHERE t.company_id = c.id AND t.use_case = 'inventario.cuadre')
  AND NOT EXISTS (
      SELECT 1 FROM tmp_126_lineas x
      WHERE NOT EXISTS (SELECT 1 FROM company_settings s
                        JOIN accounts a ON a.company_id = s.company_id AND CAST(a.id AS VARCHAR) = s.setting_value
                        WHERE s.company_id = c.id AND s.setting_key = x.clave AND a.allows_entries));

INSERT INTO journal_template_lines (template_id, position, side, account_id, uses_document_account, amounts, description, use_cost_center)
SELECT t.id, l.pos, l.side, s.setting_value::bigint, l.doc, l.amounts, l.descr, l.cc
FROM journal_templates t
JOIN tmp_126_lineas l ON l.use_case = t.use_case
JOIN company_settings s ON s.company_id = t.company_id AND s.setting_key = l.clave
WHERE NOT EXISTS (SELECT 1 FROM journal_template_lines x WHERE x.template_id = t.id);

INSERT INTO posting_rules (company_id, use_case, template_id)
SELECT t.company_id, t.use_case, t.id
FROM journal_templates t
WHERE t.use_case = 'inventario.cuadre'
  AND NOT EXISTS (SELECT 1 FROM posting_rules r WHERE r.company_id = t.company_id AND r.use_case = t.use_case);

DROP TABLE tmp_126_lineas;
--rollback UPDATE journal_entries SET template_id = NULL WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case = 'inventario.cuadre'); DELETE FROM posting_rules WHERE use_case = 'inventario.cuadre'; DELETE FROM journal_template_lines WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case = 'inventario.cuadre'); DELETE FROM journal_templates WHERE use_case = 'inventario.cuadre';
