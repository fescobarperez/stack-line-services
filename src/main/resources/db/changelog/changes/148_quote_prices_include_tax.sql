--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Cotizaciones con el IVA dentro del precio.
--
-- La caja toma el precio del catálogo con IVA incluido y la cotización se lo sumaba
-- encima: el mismo cliente veía dos totales. Lo decide cada empresa con el ajuste
-- quotes.prices_include_tax ('true' | 'false', por defecto 'false') y cada cotización
-- se queda con lo que regía al crearla. Diseño: docs/ferreteria/PLAN.md, entrega 4.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:148-quote-prices-include-tax
--comment: Las que ya existen se calcularon sumando el IVA: siguen igual.
ALTER TABLE quotes ADD COLUMN prices_include_tax BOOLEAN NOT NULL DEFAULT FALSE;
COMMENT ON COLUMN quotes.prices_include_tax IS
    'Precios, cargos y ganancia llevan el IVA dentro: se separa del total en vez de sumarse. Se fija al crearla.';
--rollback ALTER TABLE quotes DROP COLUMN prices_include_tax;
