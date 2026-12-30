--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Unidades de venta: el mismo producto se vende por libra y por quintal, por
-- pieza y por caja, cada una con su precio y su código de barras.
--
-- La existencia sigue en la unidad del producto (products.unit), que debe ser la
-- más pequeña que se vende; las demás dicen cuántas de esas traen. La unidad del
-- producto no lleva fila aquí. Diseño: docs/ferreteria/PLAN.md, entrega 2.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:145-product-sale-units
--comment: Las otras unidades en que se vende un producto. Sin precio propio, vale el del producto por lo que trae.
CREATE TABLE product_sale_units (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id BIGINT NOT NULL REFERENCES companies(id),
    product_id BIGINT NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    name       VARCHAR(40) NOT NULL,
    factor     NUMERIC(14,6) NOT NULL CONSTRAINT ck_product_sale_units_factor CHECK (factor > 0),
    price      NUMERIC(14,2) CONSTRAINT ck_product_sale_units_price CHECK (price >= 0),
    sell_step  NUMERIC(14,3) NOT NULL DEFAULT 1 CONSTRAINT ck_product_sale_units_step CHECK (sell_step > 0),
    preferred  BOOLEAN NOT NULL DEFAULT FALSE,
    active     BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_product_sale_units_name ON product_sale_units (product_id, lower(name));
CREATE INDEX ix_product_sale_units_company ON product_sale_units (company_id);
--rollback DROP TABLE product_sale_units;

--changeset erp_maya:145-barcode-sale-unit
--comment: Un código puede ser de la caja y no de la pieza. Nulo = de la unidad del producto, como todos hasta hoy.
ALTER TABLE product_barcodes ADD COLUMN sale_unit_id BIGINT REFERENCES product_sale_units(id) ON DELETE CASCADE;
CREATE INDEX ix_product_barcodes_unit ON product_barcodes (sale_unit_id) WHERE sale_unit_id IS NOT NULL;
--rollback DELETE FROM product_barcodes WHERE sale_unit_id IS NOT NULL;
--rollback ALTER TABLE product_barcodes DROP COLUMN sale_unit_id;

--changeset erp_maya:145-sale-item-unit
--comment: En qué unidad se vendió, con su nombre y lo que traía ese día; cambiar la ficha después no altera la venta. stock_quantity es lo que movió de la existencia; nulo = lo mismo que quantity, como todo lo vendido antes.
ALTER TABLE sale_items ADD COLUMN sale_unit_id BIGINT REFERENCES product_sale_units(id);
ALTER TABLE sale_items ADD COLUMN unit_name VARCHAR(40);
ALTER TABLE sale_items ADD COLUMN unit_factor NUMERIC(14,6) NOT NULL DEFAULT 1;
ALTER TABLE sale_items ADD COLUMN stock_quantity NUMERIC(14,3);
CREATE INDEX ix_sale_items_unit ON sale_items (sale_unit_id) WHERE sale_unit_id IS NOT NULL;
ALTER TABLE credit_note_items ADD COLUMN unit_name VARCHAR(40);
--rollback ALTER TABLE credit_note_items DROP COLUMN unit_name;
--rollback UPDATE sale_items SET unit_price = round(line_total / stock_quantity, 2), discount = 0, quantity = stock_quantity WHERE sale_unit_id IS NOT NULL AND stock_quantity > 0;
--rollback ALTER TABLE sale_items DROP COLUMN stock_quantity;
--rollback ALTER TABLE sale_items DROP COLUMN unit_factor;
--rollback ALTER TABLE sale_items DROP COLUMN unit_name;
--rollback ALTER TABLE sale_items DROP COLUMN sale_unit_id;
