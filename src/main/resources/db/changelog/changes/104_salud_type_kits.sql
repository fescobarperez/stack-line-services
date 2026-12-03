--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Stackline Salud · Kit de insumos por tipo de cita (fase 2d).
--
--   salud_type_supplies  lo que suele usarse en un tipo de cita, por
--                        ejemplo «Aplicación IM: 1 jeringa de 3 ml, 1
--                        torunda, 1 par de guantes». Es un atajo: quien
--                        registra los insumos de la cita lo aplica para
--                        llenar la lista y la ajusta. No carga nada solo:
--                        cada insumo registrado se cobra al precio de venta
--                        del producto, como si se agregara a mano.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:104-salud-type-supplies
--comment: Kit de insumos de cada tipo de cita.
CREATE TABLE salud_type_supplies (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id  BIGINT         NOT NULL REFERENCES companies (id),
    type_id     BIGINT         NOT NULL REFERENCES salud_appointment_types (id),
    product_id  BIGINT         NOT NULL REFERENCES products (id),
    quantity    NUMERIC(12, 3) NOT NULL,
    position    INT            NOT NULL DEFAULT 0,
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ck_salud_type_supplies_qty CHECK (quantity > 0),
    CONSTRAINT uq_salud_type_supplies UNIQUE (type_id, product_id)
);
CREATE INDEX ix_salud_type_supplies_company ON salud_type_supplies (company_id, type_id);
--rollback DROP TABLE salud_type_supplies;
