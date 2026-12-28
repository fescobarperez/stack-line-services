--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- La planilla y la depreciación llegan a contabilidad.
--
-- Cerrar una planilla decía que registraba su partida y no la registraba, y la
-- depreciación del mes solo se enseñaba. Cada una pasa a tener su caso en
-- Contabilidad → Partidas automáticas (PostingCase, Java), con la plantilla por
-- defecto que se siembra aquí. Diseño: docs/partidas-automaticas/SPEC.md.
--
-- Las planillas que ya estaban cerradas quedan como están: su partida pudo
-- hacerse a mano, y contabilizarlas ahora la duplicaría.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:142-payroll-asset-accounts
--comment: Las cuentas de la planilla y de la depreciación, con sus niveles de arriba. Si la empresa ya tiene una con ese nombre se usa esa. Idempotente.
-- Quien ya configuró la depreciación acumulada para sus bajas usa esa misma: la
-- baja descuenta lo que las partidas mensuales fueron sumando.
INSERT INTO company_settings (company_id, setting_key, setting_value, category)
SELECT s.company_id, 'posting.accumulated_depreciation', s.setting_value, 'accounting'
FROM company_settings s
JOIN accounts a ON a.company_id = s.company_id AND CAST(a.id AS VARCHAR) = s.setting_value AND a.allows_entries AND a.active
WHERE s.setting_key = 'asset_disposal.depreciation_account'
  AND NOT EXISTS (SELECT 1 FROM company_settings x WHERE x.company_id = s.company_id AND x.setting_key = 'posting.accumulated_depreciation');

-- Mismas definiciones que DefaultPostingTemplates.GROUPS y ACCOUNTS (Java). Cada
-- cuenta trae los tres niveles que necesita, así que hay grupos repetidos.
CREATE TEMPORARY TABLE tmp_142_grupos (clave VARCHAR(80), code VARCHAR(20), name VARCHAR(160), saldo VARCHAR(10), level INTEGER, padre VARCHAR(20));
INSERT INTO tmp_142_grupos VALUES
    ('posting.payroll_expense', '5', 'Costos', 'debit', 1, NULL),
    ('posting.payroll_expense', '52', 'Gastos de operación', 'debit', 2, '5'),
    ('posting.payroll_expense', '5201', 'Gastos de administración', 'debit', 3, '52'),
    ('posting.payroll_social_security', '5', 'Costos', 'debit', 1, NULL),
    ('posting.payroll_social_security', '52', 'Gastos de operación', 'debit', 2, '5'),
    ('posting.payroll_social_security', '5201', 'Gastos de administración', 'debit', 3, '52'),
    ('posting.payroll_payable', '2', 'Pasivo', 'credit', 1, NULL),
    ('posting.payroll_payable', '21', 'Pasivo corriente', 'credit', 2, '2'),
    ('posting.payroll_payable', '2104', 'Obligaciones laborales', 'credit', 3, '21'),
    ('posting.social_security_payable', '2', 'Pasivo', 'credit', 1, NULL),
    ('posting.social_security_payable', '21', 'Pasivo corriente', 'credit', 2, '2'),
    ('posting.social_security_payable', '2104', 'Obligaciones laborales', 'credit', 3, '21'),
    ('posting.payroll_tax_withheld', '2', 'Pasivo', 'credit', 1, NULL),
    ('posting.payroll_tax_withheld', '21', 'Pasivo corriente', 'credit', 2, '2'),
    ('posting.payroll_tax_withheld', '2102', 'Impuestos por pagar', 'credit', 3, '21'),
    ('posting.depreciation_expense', '5', 'Costos', 'debit', 1, NULL),
    ('posting.depreciation_expense', '52', 'Gastos de operación', 'debit', 2, '5'),
    ('posting.depreciation_expense', '5201', 'Gastos de administración', 'debit', 3, '52'),
    ('posting.accumulated_depreciation', '1', 'Activo', 'debit', 1, NULL),
    ('posting.accumulated_depreciation', '12', 'Activo no corriente', 'debit', 2, '1'),
    ('posting.accumulated_depreciation', '1202', 'Depreciación acumulada', 'credit', 3, '12');

CREATE TEMPORARY TABLE tmp_142_cuentas (clave VARCHAR(80), code VARCHAR(20), name VARCHAR(160), saldo VARCHAR(10), padre VARCHAR(20));
INSERT INTO tmp_142_cuentas VALUES
    ('posting.payroll_expense', '520101', 'Sueldos y salarios', 'debit', '5201'),
    ('posting.payroll_social_security', '520105', 'Cuotas patronales IGSS', 'debit', '5201'),
    ('posting.payroll_payable', '210401', 'Sueldos por pagar', 'credit', '2104'),
    ('posting.social_security_payable', '210402', 'IGSS por pagar', 'credit', '2104'),
    ('posting.payroll_tax_withheld', '210203', 'ISR retenido a empleados', 'credit', '2102'),
    ('posting.depreciation_expense', '520104', 'Depreciaciones', 'debit', '5201'),
    ('posting.accumulated_depreciation', '120201', 'Depreciación acumulada de activos', 'credit', '1202');

-- Dónde crearlas: empresas con el catálogo mínimo que no tienen la cuenta y que no
-- usan esos códigos para otra cosa. Donde sí, no se toca su plan: la operación dice
-- qué plantilla falta asociar. La clase (nivel 1) puede llamarse distinto.
CREATE TEMPORARY TABLE tmp_142_faltan AS
SELECT c.id AS company_id, d.clave
FROM companies c CROSS JOIN tmp_142_cuentas d
WHERE EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = c.id AND a.code = '410101')
  AND NOT EXISTS (SELECT 1 FROM company_settings s WHERE s.company_id = c.id AND s.setting_key = d.clave)
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = c.id
                  AND (a.code = d.code OR (lower(a.name) = lower(d.name) AND a.allows_entries AND a.active)))
  AND NOT EXISTS (SELECT 1 FROM accounts a JOIN tmp_142_grupos g ON g.code = a.code AND g.clave = d.clave
                  WHERE a.company_id = c.id
                    AND (a.allows_entries OR NOT a.active OR a.level <> g.level OR a.normal_balance <> g.saldo
                         OR (g.level > 1 AND lower(a.name) <> lower(g.name))));

INSERT INTO accounts (company_id, code, name, level, normal_balance, allows_entries)
SELECT DISTINCT f.company_id, g.code, g.name, g.level, g.saldo, FALSE
FROM tmp_142_faltan f JOIN tmp_142_grupos g ON g.clave = f.clave
WHERE NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = f.company_id AND a.code = g.code);

UPDATE accounts a
SET parent_id = p.id, updated_at = now()
FROM tmp_142_faltan f
JOIN tmp_142_grupos g ON g.clave = f.clave AND g.padre IS NOT NULL
JOIN accounts p ON p.company_id = f.company_id AND p.code = g.padre
WHERE a.company_id = f.company_id AND a.code = g.code AND a.parent_id IS NULL;

INSERT INTO accounts (company_id, parent_id, level, normal_balance, allows_entries, code, name)
SELECT p.company_id, p.id, p.level + 1, d.saldo, TRUE, d.code, d.name
FROM tmp_142_faltan f
JOIN tmp_142_cuentas d ON d.clave = f.clave
JOIN accounts p ON p.company_id = f.company_id AND p.code = d.padre;

INSERT INTO company_settings (company_id, setting_key, setting_value, category)
SELECT a.company_id, d.clave, CAST(min(a.id) AS VARCHAR), 'accounting'
FROM tmp_142_cuentas d
JOIN accounts a ON lower(a.name) = lower(d.name) AND a.allows_entries AND a.active
WHERE NOT EXISTS (SELECT 1 FROM company_settings s WHERE s.company_id = a.company_id AND s.setting_key = d.clave)
GROUP BY a.company_id, d.clave;

DROP TABLE tmp_142_faltan;
DROP TABLE tmp_142_cuentas;
DROP TABLE tmp_142_grupos;
--rollback DELETE FROM company_settings WHERE setting_key IN ('posting.payroll_expense', 'posting.payroll_social_security', 'posting.payroll_payable', 'posting.social_security_payable', 'posting.payroll_tax_withheld', 'posting.depreciation_expense', 'posting.accumulated_depreciation');

--changeset erp_maya:142-payroll-asset-templates
--comment: Plantillas y asociaciones por defecto de los casos de planilla y de activos fijos, para las empresas que ya existen. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates (Java). Solo donde existen todas
-- las cuentas de la plantilla: una incompleta no cuadraría nunca.
CREATE TEMPORARY TABLE tmp_142_lineas (
    use_case VARCHAR(60), pos INTEGER, side VARCHAR(6), clave VARCHAR(80), doc BOOLEAN,
    amounts VARCHAR(200), descr VARCHAR(200), cc BOOLEAN);
INSERT INTO tmp_142_lineas VALUES
    ('planilla.cierre', 1, 'debit', 'posting.payroll_expense', FALSE, 'sueldos,bonificacion', 'Sueldos {ref}', FALSE),
    ('planilla.cierre', 2, 'debit', 'posting.payroll_social_security', FALSE, 'igss_patronal', 'Cuota patronal {ref}', FALSE),
    ('planilla.cierre', 3, 'credit', 'posting.payroll_payable', FALSE, 'liquido', 'Sueldos por pagar {ref}', FALSE),
    ('planilla.cierre', 4, 'credit', 'posting.social_security_payable', FALSE, 'igss_laboral,igss_patronal', 'IGSS {ref}', FALSE),
    ('planilla.cierre', 5, 'credit', 'posting.payroll_tax_withheld', FALSE, 'isr', 'ISR retenido {ref}', FALSE),
    ('activos.depreciacion', 1, 'debit', 'posting.depreciation_expense', FALSE, 'depreciacion', '{descripcion}', FALSE),
    ('activos.depreciacion', 2, 'credit', 'posting.accumulated_depreciation', FALSE, 'depreciacion', '{descripcion}', FALSE);

CREATE TEMPORARY TABLE tmp_142_nuevas AS
SELECT c.id AS company_id, l.use_case
FROM companies c CROSS JOIN (SELECT DISTINCT use_case FROM tmp_142_lineas) l
WHERE NOT EXISTS (SELECT 1 FROM journal_templates t WHERE t.company_id = c.id AND t.use_case = l.use_case)
  AND NOT EXISTS (
      SELECT 1 FROM tmp_142_lineas x
      WHERE x.use_case = l.use_case
        AND NOT EXISTS (SELECT 1 FROM company_settings s
                        JOIN accounts a ON a.company_id = s.company_id AND CAST(a.id AS VARCHAR) = s.setting_value
                        WHERE s.company_id = c.id AND s.setting_key = x.clave AND a.allows_entries));

INSERT INTO journal_templates (company_id, use_case, name, description)
SELECT n.company_id, n.use_case, v.name, v.description
FROM tmp_142_nuevas n
JOIN (VALUES
    ('planilla.cierre',      'Cierre de planilla', 'Los sueldos y la cuota patronal son gasto; lo que se le debe a los empleados, al IGSS y a la SAT queda por pagar.'),
    ('activos.depreciacion', 'Depreciación del mes', 'Lo que los activos perdieron de valor es gasto y baja lo que valen en libros.')
) AS v(use_case, name, description) ON v.use_case = n.use_case;

INSERT INTO journal_template_lines (template_id, position, side, account_id, uses_document_account, amounts, description, use_cost_center)
SELECT t.id, l.pos, l.side, s.setting_value::bigint, l.doc, l.amounts, l.descr, l.cc
FROM tmp_142_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
JOIN tmp_142_lineas l ON l.use_case = n.use_case
JOIN company_settings s ON s.company_id = n.company_id AND s.setting_key = l.clave;

INSERT INTO posting_rules (company_id, use_case, template_id)
SELECT t.company_id, t.use_case, t.id
FROM tmp_142_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
WHERE NOT EXISTS (
    SELECT 1 FROM posting_rules r WHERE r.company_id = t.company_id AND r.use_case = t.use_case);

DROP TABLE tmp_142_nuevas;
DROP TABLE tmp_142_lineas;
--rollback UPDATE journal_entries SET template_id = NULL WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('planilla.cierre', 'activos.depreciacion')); DELETE FROM posting_rules WHERE use_case IN ('planilla.cierre', 'activos.depreciacion'); DELETE FROM journal_template_lines WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('planilla.cierre', 'activos.depreciacion')); DELETE FROM journal_templates WHERE use_case IN ('planilla.cierre', 'activos.depreciacion');

--changeset erp_maya:142-asset-depreciation-entry
--comment: La cuota de cada mes recuerda su partida, y un activo no se deprecia dos veces el mismo mes. Las cuotas de antes no dejaban partida: por eso el índice solo mira las que la tienen.
ALTER TABLE asset_depreciation ADD COLUMN journal_entry_id BIGINT REFERENCES journal_entries(id);
CREATE UNIQUE INDEX uq_asset_depreciation_month ON asset_depreciation (fixed_asset_id, period_date) WHERE journal_entry_id IS NOT NULL;
--rollback DROP INDEX uq_asset_depreciation_month; ALTER TABLE asset_depreciation DROP COLUMN journal_entry_id;
