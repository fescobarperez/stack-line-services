--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Stackline Salud · Insumos de la cita (fase 2a de insumos clínicos).
--
--   salud_appointment_supplies  los insumos usados en una cita: producto,
--                               cantidad, de dónde salen (sucursal y
--                               consultorio o bodega), lote elegido o FEFO,
--                               precio de venta al registrarlo y, al cerrar,
--                               el costo promedio. Todo insumo registrado se
--                               cobra; el único cargo automático es la
--                               consulta.
--   salud_appointments.supplies_*
--                               estado de la lista: pendiente, registrados o
--                               sin_insumos. Se factura solo con la lista
--                               cerrada (registrados o sin_insumos). Al
--                               cerrarla con renglones se descuenta la
--                               existencia y se registra la partida
--                               salud.consumo; al reabrirla se devuelve al
--                               mismo lote y lugar y se reversa la partida.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:101-salud-supplies
--comment: Insumos usados en la cita y el estado de esa lista.
CREATE TABLE salud_appointment_supplies (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id      BIGINT         NOT NULL REFERENCES companies (id),
    appointment_id  BIGINT         NOT NULL REFERENCES salud_appointments (id),
    product_id      BIGINT         NOT NULL REFERENCES products (id),
    quantity        NUMERIC(12, 3) NOT NULL,
    -- precio de venta del producto al registrarlo: lo que se cobra
    unit_price      NUMERIC(12, 2) NOT NULL DEFAULT 0,
    -- costo promedio al cerrar la lista (para la partida y el reporte)
    unit_cost       NUMERIC(12, 4),
    branch_id       BIGINT         NOT NULL REFERENCES branches (id),
    -- nulo = la bodega de la sucursal
    location_id     BIGINT         REFERENCES stock_locations (id),
    -- nulo = el lote que vence primero (FEFO) al cerrar
    lot_id          BIGINT         REFERENCES stock_lots (id),
    notes           VARCHAR(200),
    created_by      BIGINT         REFERENCES users (id),
    created_at      TIMESTAMPTZ    NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ,
    CONSTRAINT ck_salud_supplies_qty CHECK (quantity > 0),
    CONSTRAINT ck_salud_supplies_price CHECK (unit_price >= 0)
);
CREATE INDEX ix_salud_supplies_appt ON salud_appointment_supplies (appointment_id);
CREATE INDEX ix_salud_supplies_product ON salud_appointment_supplies (company_id, product_id);

ALTER TABLE salud_appointments
    ADD COLUMN supplies_status    VARCHAR(12) NOT NULL DEFAULT 'pendiente',
    ADD COLUMN supplies_closed_by BIGINT REFERENCES users (id),
    ADD COLUMN supplies_closed_at TIMESTAMPTZ,
    ADD CONSTRAINT ck_salud_appt_supplies CHECK (supplies_status IN ('pendiente', 'registrados', 'sin_insumos'));

COMMENT ON COLUMN stock_movements.movement_type IS
    'sale, sale_void, reception, transfer, adjustment, return, project_consumption, expiry_writeoff, relocation, clinical_consumption (insumos de una cita), clinical_return (insumos devueltos al reabrir la cita)';
--rollback ALTER TABLE salud_appointments DROP CONSTRAINT ck_salud_appt_supplies, DROP COLUMN supplies_closed_at, DROP COLUMN supplies_closed_by, DROP COLUMN supplies_status; DROP TABLE salud_appointment_supplies;

--changeset erp_maya:101-salud-v-appointments
--comment: La agenda sabe en qué estado está la lista de insumos de cada cita.
CREATE OR REPLACE VIEW salud_v_appointments AS
SELECT a.id, a.company_id, a.patient_id, a.professional_id, a.resource_id, a.type_id,
       a.starts_at, a.ends_at, a.status, a.source, a.reason, a.notes, a.cancel_reason,
       a.created_at, a.confirmed_at, a.arrived_at, a.started_at, a.completed_at, a.cancelled_at,
       c.name AS patient_name, c.phone AS patient_phone, p.record_number,
       u.name AS professional_name, pr.color AS professional_color,
       t.name AS type_name, t.color AS type_color,
       r.name AS resource_name,
       a.reminder_status, a.reminder_sent_at,
       a.case_id, e.id AS encounter_id, e.status AS encounter_status,
       a.plan_id, ch.id AS charge_id, ch.method AS charge_method, ch.total AS charge_total,
       t.price AS type_price,
       a.supplies_status
  FROM salud_appointments a
  JOIN salud_patients p ON p.id = a.patient_id
  JOIN clients c ON c.id = a.patient_id
  JOIN users u ON u.id = a.professional_id
  JOIN salud_professionals pr ON pr.user_id = a.professional_id
  JOIN salud_appointment_types t ON t.id = a.type_id
  LEFT JOIN salud_resources r ON r.id = a.resource_id
  LEFT JOIN salud_encounters e ON e.appointment_id = a.id
  LEFT JOIN salud_charges ch ON ch.appointment_id = a.id AND ch.status = 'vigente';
--rollback DROP VIEW salud_v_appointments; CREATE VIEW salud_v_appointments AS SELECT a.id, a.company_id, a.patient_id, a.professional_id, a.resource_id, a.type_id, a.starts_at, a.ends_at, a.status, a.source, a.reason, a.notes, a.cancel_reason, a.created_at, a.confirmed_at, a.arrived_at, a.started_at, a.completed_at, a.cancelled_at, c.name AS patient_name, c.phone AS patient_phone, p.record_number, u.name AS professional_name, pr.color AS professional_color, t.name AS type_name, t.color AS type_color, r.name AS resource_name, a.reminder_status, a.reminder_sent_at, a.case_id, e.id AS encounter_id, e.status AS encounter_status, a.plan_id, ch.id AS charge_id, ch.method AS charge_method, ch.total AS charge_total, t.price AS type_price FROM salud_appointments a JOIN salud_patients p ON p.id = a.patient_id JOIN clients c ON c.id = a.patient_id JOIN users u ON u.id = a.professional_id JOIN salud_professionals pr ON pr.user_id = a.professional_id JOIN salud_appointment_types t ON t.id = a.type_id LEFT JOIN salud_resources r ON r.id = a.resource_id LEFT JOIN salud_encounters e ON e.appointment_id = a.id LEFT JOIN salud_charges ch ON ch.appointment_id = a.id AND ch.status = 'vigente';

--changeset erp_maya:101-salud-consumo-template
--comment: Plantilla y asociación por defecto de salud.consumo para las empresas que ya existen: costo de ventas contra inventario, con las mismas cuentas posting.* que el consumo de proyectos. Mismas definiciones que DefaultPostingTemplates (Java). Idempotente.
INSERT INTO journal_templates (company_id, use_case, name, description)
SELECT c.id, 'salud.consumo', 'Consumo de insumos en la cita',
       'Los insumos usados en la cita dejan de ser inventario y pasan a costo.'
FROM companies c
WHERE NOT EXISTS (
    SELECT 1 FROM journal_templates t WHERE t.company_id = c.id AND t.use_case = 'salud.consumo');

INSERT INTO journal_template_lines (template_id, position, side, account_id, uses_document_account, amounts, description, use_cost_center)
SELECT t.id, v.pos, v.side, s.setting_value::bigint, v.doc, v.amounts, v.descr, v.cc
FROM journal_templates t
JOIN (VALUES
    ('salud.consumo', 1, 'debit',  'posting.cost_of_sales', FALSE, 'costo', '{descripcion}', TRUE),
    ('salud.consumo', 2, 'credit', 'posting.inventory',     FALSE, 'costo', '{descripcion}', TRUE)
) AS v(use_case, pos, side, clave, doc, amounts, descr, cc) ON v.use_case = t.use_case
JOIN company_settings s ON s.company_id = t.company_id AND s.setting_key = v.clave
WHERE NOT EXISTS (SELECT 1 FROM journal_template_lines l WHERE l.template_id = t.id);

INSERT INTO posting_rules (company_id, use_case, template_id)
SELECT t.company_id, t.use_case, t.id
FROM journal_templates t
WHERE t.use_case = 'salud.consumo'
  AND EXISTS (SELECT 1 FROM journal_template_lines l WHERE l.template_id = t.id)
  AND NOT EXISTS (
      SELECT 1 FROM posting_rules r WHERE r.company_id = t.company_id AND r.use_case = t.use_case);
--rollback DELETE FROM posting_rules WHERE use_case = 'salud.consumo'; DELETE FROM journal_template_lines WHERE template_id IN (SELECT id FROM journal_templates WHERE use_case = 'salud.consumo'); DELETE FROM journal_templates WHERE use_case = 'salud.consumo';
