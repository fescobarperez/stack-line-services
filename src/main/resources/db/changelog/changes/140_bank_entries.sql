--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Lo que el banco cobra y paga, y el saldo con que arranca una cuenta, llegan a
-- contabilidad.
--
-- Una comisión o un interés del estado de cuenta no se podía anotar, y el saldo
-- inicial de una cuenta nueva no dejaba partida. Cada uno pasa a tener su caso en
-- Contabilidad → Partidas automáticas (PostingCase, Java), con la plantilla por
-- defecto que se siembra aquí. Diseño: docs/partidas-automaticas/SPEC.md.
--
-- Las cuentas bancarias que ya existían quedan como están: su saldo inicial pudo
-- anotarse a mano, y contabilizarlo ahora lo duplicaría.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:140-bank-ledger-accounts
--comment: Comisiones bancarias e Intereses ganados, con sus niveles de arriba. Si la empresa ya tiene una con ese nombre se usa esa. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates.GROUPS y ACCOUNTS (Java).
CREATE TEMPORARY TABLE tmp_140_grupos (clave VARCHAR(80), code VARCHAR(20), name VARCHAR(160), saldo VARCHAR(10), level INTEGER, padre VARCHAR(20));
INSERT INTO tmp_140_grupos VALUES
    ('posting.bank_fees',     '6',    'Gastos financieros',    'debit',  1, NULL),
    ('posting.bank_fees',     '61',   'Gastos bancarios',      'debit',  2, '6'),
    ('posting.bank_fees',     '6101', 'Comisiones',            'debit',  3, '61'),
    ('posting.bank_interest', '4',    'Ingresos',              'credit', 1, NULL),
    ('posting.bank_interest', '42',   'Otros ingresos',        'credit', 2, '4'),
    ('posting.bank_interest', '4201', 'Productos financieros', 'credit', 3, '42');

CREATE TEMPORARY TABLE tmp_140_cuentas (clave VARCHAR(80), code VARCHAR(20), name VARCHAR(160), saldo VARCHAR(10), padre VARCHAR(20));
INSERT INTO tmp_140_cuentas VALUES
    ('posting.bank_fees',     '610101', 'Comisiones bancarias', 'debit',  '6101'),
    ('posting.bank_interest', '420101', 'Intereses ganados',    'credit', '4201');

-- Dónde crearlas: empresas con el catálogo mínimo que no tienen la cuenta y que no
-- usan esos códigos para otra cosa. Donde sí, no se toca su plan: la operación dice
-- qué plantilla falta asociar. La clase (nivel 1) puede llamarse distinto.
CREATE TEMPORARY TABLE tmp_140_faltan AS
SELECT c.id AS company_id, d.clave
FROM companies c CROSS JOIN tmp_140_cuentas d
WHERE EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = c.id AND a.code = '410101')
  AND NOT EXISTS (SELECT 1 FROM company_settings s WHERE s.company_id = c.id AND s.setting_key = d.clave)
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = c.id
                  AND (a.code = d.code OR (lower(a.name) = lower(d.name) AND a.allows_entries AND a.active)))
  AND NOT EXISTS (SELECT 1 FROM accounts a JOIN tmp_140_grupos g ON g.code = a.code AND g.clave = d.clave
                  WHERE a.company_id = c.id
                    AND (a.allows_entries OR NOT a.active OR a.level <> g.level OR a.normal_balance <> g.saldo
                         OR (g.level > 1 AND lower(a.name) <> lower(g.name))));

INSERT INTO accounts (company_id, code, name, level, normal_balance, allows_entries)
SELECT f.company_id, g.code, g.name, g.level, g.saldo, FALSE
FROM tmp_140_faltan f JOIN tmp_140_grupos g ON g.clave = f.clave
WHERE NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = f.company_id AND a.code = g.code);

UPDATE accounts a
SET parent_id = p.id, updated_at = now()
FROM tmp_140_faltan f
JOIN tmp_140_grupos g ON g.clave = f.clave AND g.padre IS NOT NULL
JOIN accounts p ON p.company_id = f.company_id AND p.code = g.padre
WHERE a.company_id = f.company_id AND a.code = g.code AND a.parent_id IS NULL;

INSERT INTO accounts (company_id, parent_id, level, normal_balance, allows_entries, code, name)
SELECT p.company_id, p.id, p.level + 1, d.saldo, TRUE, d.code, d.name
FROM tmp_140_faltan f
JOIN tmp_140_cuentas d ON d.clave = f.clave
JOIN accounts p ON p.company_id = f.company_id AND p.code = d.padre;

INSERT INTO company_settings (company_id, setting_key, setting_value, category)
SELECT a.company_id, d.clave, CAST(min(a.id) AS VARCHAR), 'accounting'
FROM tmp_140_cuentas d
JOIN accounts a ON lower(a.name) = lower(d.name) AND a.allows_entries AND a.active
WHERE NOT EXISTS (SELECT 1 FROM company_settings s WHERE s.company_id = a.company_id AND s.setting_key = d.clave)
GROUP BY a.company_id, d.clave;

DROP TABLE tmp_140_faltan;
DROP TABLE tmp_140_cuentas;
DROP TABLE tmp_140_grupos;
--rollback DELETE FROM company_settings WHERE setting_key IN ('posting.bank_fees', 'posting.bank_interest');

--changeset erp_maya:140-bank-posting-templates
--comment: Plantillas y asociaciones por defecto de los casos de bancos, para las empresas que ya existen. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates (Java). Solo donde existen todas
-- las cuentas de la plantilla: una incompleta no cuadraría nunca.
CREATE TEMPORARY TABLE tmp_140_lineas (
    use_case VARCHAR(60), pos INTEGER, side VARCHAR(6), clave VARCHAR(80), doc BOOLEAN,
    amounts VARCHAR(200), descr VARCHAR(200), cc BOOLEAN);
INSERT INTO tmp_140_lineas VALUES
    ('banco.saldo_inicial', 1, 'debit',  'posting.bank',              TRUE,  'saldo', '{descripcion}', FALSE),
    ('banco.saldo_inicial', 2, 'credit', 'posting.retained_earnings', FALSE, 'saldo', '{descripcion}', FALSE),
    ('banco.comision',      1, 'debit',  'posting.bank_fees',         FALSE, 'monto', '{descripcion}', FALSE),
    ('banco.comision',      2, 'credit', 'posting.bank',              TRUE,  'monto', '{descripcion}', FALSE),
    ('banco.interes',       1, 'debit',  'posting.bank',              TRUE,  'monto', '{descripcion}', FALSE),
    ('banco.interes',       2, 'credit', 'posting.bank_interest',     FALSE, 'monto', '{descripcion}', FALSE);

CREATE TEMPORARY TABLE tmp_140_nuevas AS
SELECT c.id AS company_id, l.use_case
FROM companies c CROSS JOIN (SELECT DISTINCT use_case FROM tmp_140_lineas) l
WHERE NOT EXISTS (SELECT 1 FROM journal_templates t WHERE t.company_id = c.id AND t.use_case = l.use_case)
  AND NOT EXISTS (
      SELECT 1 FROM tmp_140_lineas x
      WHERE x.use_case = l.use_case
        AND NOT EXISTS (SELECT 1 FROM company_settings s
                        JOIN accounts a ON a.company_id = s.company_id AND CAST(a.id AS VARCHAR) = s.setting_value
                        WHERE s.company_id = c.id AND s.setting_key = x.clave AND a.allows_entries));

INSERT INTO journal_templates (company_id, use_case, name, description)
SELECT n.company_id, n.use_case, v.name, v.description
FROM tmp_140_nuevas n
JOIN (VALUES
    ('banco.saldo_inicial', 'Saldo inicial de una cuenta bancaria', 'Lo que ya había en el banco al agregar la cuenta entra contra el patrimonio.'),
    ('banco.comision',      'Comisión del banco', 'Lo que cobra el banco es un gasto y sale de la cuenta.'),
    ('banco.interes',       'Interés ganado en el banco', 'Lo que paga el banco entra a la cuenta y es un ingreso.')
) AS v(use_case, name, description) ON v.use_case = n.use_case;

INSERT INTO journal_template_lines (template_id, position, side, account_id, uses_document_account, amounts, description, use_cost_center)
SELECT t.id, l.pos, l.side, s.setting_value::bigint, l.doc, l.amounts, l.descr, l.cc
FROM tmp_140_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
JOIN tmp_140_lineas l ON l.use_case = n.use_case
JOIN company_settings s ON s.company_id = n.company_id AND s.setting_key = l.clave;

INSERT INTO posting_rules (company_id, use_case, template_id)
SELECT t.company_id, t.use_case, t.id
FROM tmp_140_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
WHERE NOT EXISTS (
    SELECT 1 FROM posting_rules r WHERE r.company_id = t.company_id AND r.use_case = t.use_case);

DROP TABLE tmp_140_nuevas;
DROP TABLE tmp_140_lineas;
--rollback UPDATE journal_entries SET template_id = NULL WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('banco.saldo_inicial', 'banco.comision', 'banco.interes')); DELETE FROM posting_rules WHERE use_case IN ('banco.saldo_inicial', 'banco.comision', 'banco.interes'); DELETE FROM journal_template_lines WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('banco.saldo_inicial', 'banco.comision', 'banco.interes')); DELETE FROM journal_templates WHERE use_case IN ('banco.saldo_inicial', 'banco.comision', 'banco.interes');
