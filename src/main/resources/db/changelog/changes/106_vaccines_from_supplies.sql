--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Vacunas al carnet desde los insumos de la cita (fase 5, mejora 1).
--
--   products.is_vaccine      el producto es una vacuna. Al cerrar la lista de
--                            insumos de una cita, cada renglón con él se
--                            anota solo en el carnet del paciente.
--   salud_patient_vaccines   la vacuna anotada así guarda el producto, el
--                            lote (código y vencimiento tal como estaban), la
--                            cita y el renglón de insumo que la originó. Las
--                            anotadas a mano siguen igual: sin renglón.
--
-- Una vacuna por renglón de insumo. Si el renglón se quita (lista reabierta),
-- la vacuna sale del carnet con él.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:106-products-is-vaccine
--comment: Marca de vacuna en la ficha del producto.
ALTER TABLE products ADD COLUMN is_vaccine BOOLEAN NOT NULL DEFAULT FALSE;
--rollback ALTER TABLE products DROP COLUMN is_vaccine;

--changeset erp_maya:106-vaccines-from-supplies
--comment: Carnet de vacunas con producto, lote y la cita de donde salió.
ALTER TABLE salud_patient_vaccines
    ADD COLUMN product_id             BIGINT REFERENCES products (id),
    ADD COLUMN lot_id                 BIGINT REFERENCES stock_lots (id),
    ADD COLUMN lot_code               VARCHAR(40),
    ADD COLUMN lot_expiry             DATE,
    ADD COLUMN appointment_id         BIGINT REFERENCES salud_appointments (id) ON DELETE SET NULL,
    ADD COLUMN appointment_supply_id  BIGINT REFERENCES salud_appointment_supplies (id) ON DELETE CASCADE,
    ADD COLUMN created_by             BIGINT REFERENCES users (id),
    ADD COLUMN created_at             TIMESTAMPTZ;
CREATE UNIQUE INDEX uq_salud_vaccines_supply ON salud_patient_vaccines (appointment_supply_id)
    WHERE appointment_supply_id IS NOT NULL;
CREATE INDEX ix_salud_vaccines_appointment ON salud_patient_vaccines (appointment_id)
    WHERE appointment_id IS NOT NULL;
CREATE INDEX ix_salud_vaccines_lot ON salud_patient_vaccines (lot_id)
    WHERE lot_id IS NOT NULL;
--rollback DROP INDEX ix_salud_vaccines_lot; DROP INDEX ix_salud_vaccines_appointment; DROP INDEX uq_salud_vaccines_supply; ALTER TABLE salud_patient_vaccines DROP COLUMN created_at, DROP COLUMN created_by, DROP COLUMN appointment_supply_id, DROP COLUMN appointment_id, DROP COLUMN lot_expiry, DROP COLUMN lot_code, DROP COLUMN lot_id, DROP COLUMN product_id;
