--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Reglas con las que se calculó el total de cada cotización.
--
-- El redondeo (quotes.rounding_step / _mode) y la base de la ganancia
-- (quotes.profit_base) se leían siempre de la configuración vigente: al
-- cambiarla, las cotizaciones ya enviadas cambiaban de total con solo abrir
-- la lista. Lo mismo pasaba al marcar un concepto como gasto operativo. Se
-- guardan en el documento, como la tasa de IVA (038).
--
-- En las cotizaciones quedan en NULL a propósito: la configuración de hoy
-- puede no ser la de cuando se enviaron. QuoteChargeService.reglasPara les
-- pone, la primera vez que se consultan, las que dan su total guardado.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:115-quote-frozen-rules
--comment: Redondeo y base de la ganancia en la cotización, y si cada cargo contó como gasto operativo.
ALTER TABLE quotes
    ADD COLUMN rounding_step NUMERIC(7,2),
    ADD COLUMN rounding_mode VARCHAR(10),
    ADD COLUMN profit_base   VARCHAR(20);
COMMENT ON COLUMN quotes.rounding_step IS
    'Paso de redondeo con el que se calculó el total. NULL = enviada antes de guardarse.';
ALTER TABLE quote_charges ADD COLUMN is_operating BOOLEAN;
UPDATE quote_charges c SET is_operating = k.is_operating
FROM charge_categories k WHERE k.id = c.category_id;
--rollback ALTER TABLE quote_charges DROP COLUMN is_operating;
--rollback ALTER TABLE quotes DROP COLUMN profit_base, DROP COLUMN rounding_mode, DROP COLUMN rounding_step;
