--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Fidelización: los puntos se ganan y se canjean en la venta.
--
-- Las cuentas y sus movimientos existían, pero ninguna venta los tocaba. La
-- venta guarda ahora a qué cuenta sumó, cuántos puntos dio, cuántos se
-- canjearon y cuánto valieron: con eso una anulación o una nota de crédito
-- los devuelve sin recalcular con reglas que pudieron cambiar.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:122-sale-loyalty
--comment: Puntos que dio y que canjeó cada venta. Nulo o cero en las que no pasaron por el programa.
ALTER TABLE sales ADD COLUMN loyalty_account_id BIGINT REFERENCES loyalty_accounts (id);
ALTER TABLE sales ADD COLUMN loyalty_points_earned INTEGER NOT NULL DEFAULT 0;
ALTER TABLE sales ADD COLUMN loyalty_points_redeemed INTEGER NOT NULL DEFAULT 0;
ALTER TABLE sales ADD COLUMN loyalty_discount NUMERIC(14,2) NOT NULL DEFAULT 0;
COMMENT ON COLUMN sales.loyalty_discount IS
    'Lo que se rebajó por puntos canjeados. Ya va incluido en discount_total.';
--rollback ALTER TABLE sales DROP COLUMN loyalty_discount; ALTER TABLE sales DROP COLUMN loyalty_points_redeemed; ALTER TABLE sales DROP COLUMN loyalty_points_earned; ALTER TABLE sales DROP COLUMN loyalty_account_id;

--changeset erp_maya:122-loyalty-activity
--comment: Última actividad de la cuenta, para la expiración por inactividad. Las que ya existen arrancan hoy: nadie pierde puntos al desplegar.
ALTER TABLE loyalty_accounts ADD COLUMN last_activity_date DATE NOT NULL DEFAULT CURRENT_DATE;
CREATE INDEX ix_loyalty_movements_company ON loyalty_movements (company_id, id DESC);
--rollback DROP INDEX ix_loyalty_movements_company; ALTER TABLE loyalty_accounts DROP COLUMN last_activity_date;
