--liquibase formatted sql

--changeset erp_maya:157-cash-count
--comment: Cuántos billetes y monedas de cada valor se contaron al cerrar la caja.
ALTER TABLE cash_registers ADD COLUMN cash_count JSONB;
COMMENT ON COLUMN cash_registers.cash_count IS 'Conteo por denominación con que se cerró: [{kind: bill|coin, value, quantity}]. Suma closing_amount. Vacío = se escribió solo el total.';
--rollback ALTER TABLE cash_registers DROP COLUMN cash_count;
