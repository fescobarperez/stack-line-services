--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Lo que rodea a una factura también llega a contabilidad.
--
-- El POS, los proyectos y la clínica ya dejaban la partida de cada factura. Faltaba:
--   · lo que falta o sobra en la gaveta al cerrar un turno;
--   · la tarjeta y la transferencia, que se quedaban en Caja y no salían en Bancos;
--   · el anticipo de un cliente, que se restaba de Clientes sin que debiera nada;
--   · el gasto que se anota a mano en un proyecto;
--   · en la clínica, anular la factura de un anticipo o de un paquete no se los
--     quitaba al paciente.
--
-- Lo anterior queda como está: contabilizarlo ahora podría duplicar partidas hechas
-- a mano. Diseño: docs/partidas-automaticas/SPEC.md.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:143-cash-difference-account
--comment: La cuenta de lo que falta o sobra en la caja, con sus niveles de arriba. Si la empresa ya tiene una con ese nombre se usa esa. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates.GROUPS y ACCOUNTS (Java).
CREATE TEMPORARY TABLE tmp_143_grupos (clave VARCHAR(80), code VARCHAR(20), name VARCHAR(160), saldo VARCHAR(10), level INTEGER, padre VARCHAR(20));
INSERT INTO tmp_143_grupos VALUES
    ('posting.cash_difference', '5', 'Costos', 'debit', 1, NULL),
    ('posting.cash_difference', '52', 'Gastos de operación', 'debit', 2, '5'),
    ('posting.cash_difference', '5201', 'Gastos de administración', 'debit', 3, '52');

CREATE TEMPORARY TABLE tmp_143_cuentas (clave VARCHAR(80), code VARCHAR(20), name VARCHAR(160), saldo VARCHAR(10), padre VARCHAR(20));
INSERT INTO tmp_143_cuentas VALUES
    ('posting.cash_difference', '520108', 'Faltantes y sobrantes de caja', 'debit', '5201');

-- Dónde crearlas: empresas con el catálogo mínimo que no tienen la cuenta y que no
-- usan esos códigos para otra cosa. Donde sí, no se toca su plan: la operación dice
-- qué plantilla falta asociar. La clase (nivel 1) puede llamarse distinto.
CREATE TEMPORARY TABLE tmp_143_faltan AS
SELECT c.id AS company_id, d.clave
FROM companies c CROSS JOIN tmp_143_cuentas d
WHERE EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = c.id AND a.code = '410101')
  AND NOT EXISTS (SELECT 1 FROM company_settings s WHERE s.company_id = c.id AND s.setting_key = d.clave)
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = c.id
                  AND (a.code = d.code OR (lower(a.name) = lower(d.name) AND a.allows_entries AND a.active)))
  AND NOT EXISTS (SELECT 1 FROM accounts a JOIN tmp_143_grupos g ON g.code = a.code AND g.clave = d.clave
                  WHERE a.company_id = c.id
                    AND (a.allows_entries OR NOT a.active OR a.level <> g.level OR a.normal_balance <> g.saldo
                         OR (g.level > 1 AND lower(a.name) <> lower(g.name))));

INSERT INTO accounts (company_id, code, name, level, normal_balance, allows_entries)
SELECT DISTINCT f.company_id, g.code, g.name, g.level, g.saldo, FALSE
FROM tmp_143_faltan f JOIN tmp_143_grupos g ON g.clave = f.clave
WHERE NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = f.company_id AND a.code = g.code);

UPDATE accounts a
SET parent_id = p.id, updated_at = now()
FROM tmp_143_faltan f
JOIN tmp_143_grupos g ON g.clave = f.clave AND g.padre IS NOT NULL
JOIN accounts p ON p.company_id = f.company_id AND p.code = g.padre
WHERE a.company_id = f.company_id AND a.code = g.code AND a.parent_id IS NULL;

INSERT INTO accounts (company_id, parent_id, level, normal_balance, allows_entries, code, name)
SELECT p.company_id, p.id, p.level + 1, d.saldo, TRUE, d.code, d.name
FROM tmp_143_faltan f
JOIN tmp_143_cuentas d ON d.clave = f.clave
JOIN accounts p ON p.company_id = f.company_id AND p.code = d.padre;

INSERT INTO company_settings (company_id, setting_key, setting_value, category)
SELECT a.company_id, d.clave, CAST(min(a.id) AS VARCHAR), 'accounting'
FROM tmp_143_cuentas d
JOIN accounts a ON lower(a.name) = lower(d.name) AND a.allows_entries AND a.active
WHERE NOT EXISTS (SELECT 1 FROM company_settings s WHERE s.company_id = a.company_id AND s.setting_key = d.clave)
GROUP BY a.company_id, d.clave;

DROP TABLE tmp_143_faltan;
DROP TABLE tmp_143_cuentas;
DROP TABLE tmp_143_grupos;
--rollback DELETE FROM company_settings WHERE setting_key = 'posting.cash_difference';

--changeset erp_maya:143-around-invoice-templates
--comment: Plantillas y asociaciones por defecto de los casos nuevos, para las empresas que ya existen. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates (Java). Solo donde existen todas
-- las cuentas de la plantilla: una incompleta no cuadraría nunca.
CREATE TEMPORARY TABLE tmp_143_lineas (
    use_case VARCHAR(60), pos INTEGER, side VARCHAR(6), clave VARCHAR(80), doc BOOLEAN,
    amounts VARCHAR(200), descr VARCHAR(200), cc BOOLEAN);
INSERT INTO tmp_143_lineas VALUES
    ('pos.cobro_banco', 1, 'debit', 'posting.bank', TRUE, 'monto', '{descripcion}', FALSE),
    ('pos.cobro_banco', 2, 'credit', 'posting.cash', FALSE, 'monto', '{descripcion}', FALSE),
    ('caja.diferencia', 1, 'debit', 'posting.cash_difference', FALSE, 'faltante', '{descripcion}', FALSE),
    ('caja.diferencia', 2, 'credit', 'posting.cash', FALSE, 'faltante', '{descripcion}', FALSE),
    ('caja.diferencia', 3, 'debit', 'posting.cash', FALSE, 'sobrante', '{descripcion}', FALSE),
    ('caja.diferencia', 4, 'credit', 'posting.cash_difference', FALSE, 'sobrante', '{descripcion}', FALSE),
    ('cxc.anticipo', 1, 'debit', 'posting.cash', TRUE, 'monto', '{descripcion}', FALSE),
    ('cxc.anticipo', 2, 'credit', 'posting.customer_advance', FALSE, 'monto', '{descripcion}', FALSE),
    ('cxc.anticipo_aplicado', 1, 'debit', 'posting.customer_advance', FALSE, 'monto', '{descripcion}', FALSE),
    ('cxc.anticipo_aplicado', 2, 'credit', 'posting.receivable', FALSE, 'monto', '{descripcion}', FALSE),
    ('proyecto.gasto', 1, 'debit', 'posting.cost_of_sales', FALSE, 'gasto', '{descripcion}', TRUE),
    ('proyecto.gasto', 2, 'credit', 'posting.cash', TRUE, 'gasto', '{descripcion}', TRUE);

CREATE TEMPORARY TABLE tmp_143_nuevas AS
SELECT c.id AS company_id, l.use_case
FROM companies c CROSS JOIN (SELECT DISTINCT use_case FROM tmp_143_lineas) l
WHERE NOT EXISTS (SELECT 1 FROM journal_templates t WHERE t.company_id = c.id AND t.use_case = l.use_case)
  AND NOT EXISTS (
      SELECT 1 FROM tmp_143_lineas x
      WHERE x.use_case = l.use_case
        AND NOT EXISTS (SELECT 1 FROM company_settings s
                        JOIN accounts a ON a.company_id = s.company_id AND CAST(a.id AS VARCHAR) = s.setting_value
                        WHERE s.company_id = c.id AND s.setting_key = x.clave AND a.allows_entries));

INSERT INTO journal_templates (company_id, use_case, name, description)
SELECT n.company_id, n.use_case, v.name, v.description
FROM tmp_143_nuevas n
JOIN (VALUES
    ('pos.cobro_banco',       'Tarjeta o transferencia al banco', 'Lo cobrado con tarjeta o transferencia pasa de la caja a la cuenta de banco que lo recibe.'),
    ('caja.diferencia',       'Diferencia al cerrar la caja', 'Lo que falta sale de la caja como gasto; lo que sobra entra a la caja y lo baja.'),
    ('cxc.anticipo',          'Anticipo de cliente', 'El dinero entra a la caja o al banco y se le debe al cliente hasta que se le factura.'),
    ('cxc.anticipo_aplicado', 'Anticipo aplicado a una factura', 'El anticipo deja de deberse al cliente y baja lo que él debe de la factura.'),
    ('proyecto.gasto',        'Gasto del proyecto', 'El gasto es costo del proyecto, en su centro, y sale de la caja o el banco con que se pagó.')
) AS v(use_case, name, description) ON v.use_case = n.use_case;

INSERT INTO journal_template_lines (template_id, position, side, account_id, uses_document_account, amounts, description, use_cost_center)
SELECT t.id, l.pos, l.side, s.setting_value::bigint, l.doc, l.amounts, l.descr, l.cc
FROM tmp_143_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
JOIN tmp_143_lineas l ON l.use_case = n.use_case
JOIN company_settings s ON s.company_id = n.company_id AND s.setting_key = l.clave;

INSERT INTO posting_rules (company_id, use_case, template_id)
SELECT t.company_id, t.use_case, t.id
FROM tmp_143_nuevas n
JOIN journal_templates t ON t.company_id = n.company_id AND t.use_case = n.use_case
WHERE NOT EXISTS (
    SELECT 1 FROM posting_rules r WHERE r.company_id = t.company_id AND r.use_case = t.use_case);

DROP TABLE tmp_143_nuevas;
DROP TABLE tmp_143_lineas;
--rollback UPDATE journal_entries SET template_id = NULL WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('pos.cobro_banco', 'caja.diferencia', 'cxc.anticipo', 'cxc.anticipo_aplicado', 'proyecto.gasto')); DELETE FROM posting_rules WHERE use_case IN ('pos.cobro_banco', 'caja.diferencia', 'cxc.anticipo', 'cxc.anticipo_aplicado', 'proyecto.gasto'); DELETE FROM journal_template_lines WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case IN ('pos.cobro_banco', 'caja.diferencia', 'cxc.anticipo', 'cxc.anticipo_aplicado', 'proyecto.gasto')); DELETE FROM journal_templates WHERE use_case IN ('pos.cobro_banco', 'caja.diferencia', 'cxc.anticipo', 'cxc.anticipo_aplicado', 'proyecto.gasto');

--changeset erp_maya:143-bank-receives-sales
--comment: A qué cuenta bancaria entran la tarjeta y la transferencia del POS, los proyectos y la clínica: una por empresa y medio. El movimiento recuerda su venta para deshacerlo al anularla.
ALTER TABLE bank_accounts
    ADD COLUMN receives_card     BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN receives_transfer BOOLEAN NOT NULL DEFAULT FALSE;
CREATE UNIQUE INDEX uq_bank_accounts_card ON bank_accounts (company_id) WHERE receives_card;
CREATE UNIQUE INDEX uq_bank_accounts_transfer ON bank_accounts (company_id) WHERE receives_transfer;
ALTER TABLE bank_movements ADD COLUMN sale_id BIGINT REFERENCES sales (id);
CREATE INDEX ix_bank_movements_sale ON bank_movements (sale_id) WHERE sale_id IS NOT NULL;
--rollback DROP INDEX ix_bank_movements_sale; ALTER TABLE bank_movements DROP COLUMN sale_id; DROP INDEX uq_bank_accounts_transfer; DROP INDEX uq_bank_accounts_card; ALTER TABLE bank_accounts DROP COLUMN receives_transfer; ALTER TABLE bank_accounts DROP COLUMN receives_card;

--changeset erp_maya:143-client-advances
--comment: Lo que un cliente adelantó sin deber nada y lo que de eso ya se usó en sus facturas. Con signo: + recibido, − aplicado. Su suma es lo que hay en Anticipos de clientes.
CREATE TABLE client_advances (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id  BIGINT         NOT NULL REFERENCES companies (id),
    client_id   BIGINT         NOT NULL REFERENCES clients (id),
    -- el de un proyecto solo se usa en las facturas de ese proyecto
    project_id  BIGINT         REFERENCES projects (id),
    payment_id  BIGINT         REFERENCES payments (id),
    sale_id     BIGINT         REFERENCES sales (id),
    amount      NUMERIC(16, 2) NOT NULL,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ck_client_advances_amount CHECK (amount <> 0),
    CONSTRAINT ck_client_advances_origin CHECK (payment_id IS NOT NULL OR sale_id IS NOT NULL)
);
CREATE INDEX ix_client_advances_client ON client_advances (company_id, client_id);
CREATE INDEX ix_client_advances_sale ON client_advances (sale_id) WHERE sale_id IS NOT NULL;
--rollback DROP TABLE client_advances;

--changeset erp_maya:143-project-cost-paid-with
--comment: De dónde salió el dinero de un gasto anotado a mano. Vacío en los de antes, que no dejaron partida, y en los que vienen de bodega o de un proveedor, que tienen la suya.
ALTER TABLE project_costs
    ADD COLUMN paid_with        VARCHAR(12),
    ADD COLUMN bank_movement_id BIGINT REFERENCES bank_movements (id),
    ADD CONSTRAINT ck_project_costs_paid_with CHECK (paid_with IN ('caja', 'banco', 'registrado'));
--rollback ALTER TABLE project_costs DROP CONSTRAINT ck_project_costs_paid_with; ALTER TABLE project_costs DROP COLUMN bank_movement_id; ALTER TABLE project_costs DROP COLUMN paid_with;

--changeset erp_maya:143-health-credit-returned
--comment: El anticipo que se devuelve al anular su factura o acreditarla deja de ser saldo del paciente.
ALTER TABLE salud_credits DROP CONSTRAINT ck_salud_credits_kind;
ALTER TABLE salud_credits DROP CONSTRAINT ck_salud_credits_sign;
ALTER TABLE salud_credits ADD CONSTRAINT ck_salud_credits_kind CHECK (kind IN ('anticipo', 'aplicado', 'reverso', 'devuelto'));
ALTER TABLE salud_credits ADD CONSTRAINT ck_salud_credits_sign
    CHECK ((kind IN ('aplicado', 'devuelto') AND amount < 0) OR (kind NOT IN ('aplicado', 'devuelto') AND amount > 0));
CREATE INDEX ix_salud_credits_sale ON salud_credits (sale_id) WHERE sale_id IS NOT NULL;
CREATE INDEX ix_salud_ppk_sale ON salud_patient_packages (sale_id) WHERE sale_id IS NOT NULL;
--rollback DROP INDEX ix_salud_ppk_sale; DROP INDEX ix_salud_credits_sale; DELETE FROM salud_credits WHERE kind = 'devuelto'; ALTER TABLE salud_credits DROP CONSTRAINT ck_salud_credits_sign; ALTER TABLE salud_credits DROP CONSTRAINT ck_salud_credits_kind; ALTER TABLE salud_credits ADD CONSTRAINT ck_salud_credits_kind CHECK (kind IN ('anticipo', 'aplicado', 'reverso')); ALTER TABLE salud_credits ADD CONSTRAINT ck_salud_credits_sign CHECK ((kind = 'aplicado' AND amount < 0) OR (kind <> 'aplicado' AND amount > 0));
