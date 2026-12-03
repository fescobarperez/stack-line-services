--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Stackline Salud · Caja de la clínica (fase 2b de insumos clínicos).
--
--   salud_charge_groups     un cobro de una o varias citas con una sola
--                           factura: a quién se facturó, total, forma de
--                           pago y quién cobró. Cada cita conserva su
--                           propio cobro (salud_charges), así sigue el
--                           candado de un cobro vigente por cita.
--   salud_charges.group_id, supplies_amount, extras_amount
--                           el grupo al que pertenece el cobro y cuánto de
--                           su total son insumos y servicios extra (el
--                           resto es la consulta).
--   salud_settings.require_supplies_closed, bill_to_default
--                           si se factura solo con la lista de insumos
--                           cerrada (sí) y a quién se factura por defecto
--                           (al responsable de pago, si el paciente lo
--                           tiene). Configurable por empresa.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:102-salud-charge-groups
--comment: Cobro de varias citas en una factura, con su desglose y los ajustes de la caja.
CREATE TABLE salud_charge_groups (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id         BIGINT         NOT NULL REFERENCES companies (id),
    sale_id            BIGINT         REFERENCES sales (id),
    -- nulo = consumidor final
    bill_to_client_id  BIGINT         REFERENCES clients (id),
    bill_to_name       VARCHAR(150)   NOT NULL,
    total              NUMERIC(12, 2) NOT NULL,
    payment_method     VARCHAR(20),
    status             VARCHAR(10)    NOT NULL DEFAULT 'vigente',
    notes              VARCHAR(300),
    created_by         BIGINT         REFERENCES users (id),
    created_at         TIMESTAMPTZ    NOT NULL DEFAULT now(),
    voided_at          TIMESTAMPTZ,
    voided_by          BIGINT         REFERENCES users (id),
    void_reason        VARCHAR(300),
    CONSTRAINT ck_salud_cgroups_status CHECK (status IN ('vigente', 'anulado')),
    CONSTRAINT ck_salud_cgroups_total CHECK (total >= 0)
);
CREATE INDEX ix_salud_cgroups_company ON salud_charge_groups (company_id, created_at DESC);

ALTER TABLE salud_charges
    ADD COLUMN group_id        BIGINT REFERENCES salud_charge_groups (id),
    ADD COLUMN supplies_amount NUMERIC(12, 2) NOT NULL DEFAULT 0,
    ADD COLUMN extras_amount   NUMERIC(12, 2) NOT NULL DEFAULT 0;
CREATE INDEX ix_salud_charges_group ON salud_charges (group_id);

ALTER TABLE salud_settings
    ADD COLUMN require_supplies_closed BOOLEAN     NOT NULL DEFAULT TRUE,
    ADD COLUMN bill_to_default         VARCHAR(12) NOT NULL DEFAULT 'responsable',
    ADD CONSTRAINT ck_salud_settings_bill_to CHECK (bill_to_default IN ('responsable', 'paciente'));
--rollback ALTER TABLE salud_settings DROP CONSTRAINT ck_salud_settings_bill_to, DROP COLUMN bill_to_default, DROP COLUMN require_supplies_closed; DROP INDEX ix_salud_charges_group; ALTER TABLE salud_charges DROP COLUMN extras_amount, DROP COLUMN supplies_amount, DROP COLUMN group_id; DROP TABLE salud_charge_groups;
