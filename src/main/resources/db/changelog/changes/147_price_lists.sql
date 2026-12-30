--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Precios por lista y por volumen.
--
-- Una lista («Mayorista») es un porcentaje bajo el precio público y puede tener
-- precio propio en algunos productos; se asigna en la ficha del cliente. El precio
-- por volumen («desde 12, Q 5.90») es para todos. De los que le tocan al cliente se
-- cobra el más bajo: lo calcula PriceService. Diseño: docs/ferreteria/PLAN.md, entrega 4.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:147-price-lists
--comment: Listas de precios. percent_off es lo que baja del precio público; 0 = solo sus precios propios.
CREATE TABLE price_lists (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id  BIGINT NOT NULL REFERENCES companies(id),
    name        VARCHAR(60) NOT NULL,
    percent_off NUMERIC(5,2) NOT NULL DEFAULT 0 CONSTRAINT ck_price_lists_percent CHECK (percent_off >= 0 AND percent_off < 100),
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_price_lists_name ON price_lists (company_id, lower(name));
--rollback DROP TABLE price_lists;

--changeset erp_maya:147-product-prices
--comment: Otros precios de un producto además del público. Con lista: el precio propio de esa lista, que reemplaza a su porcentaje. Sin lista: precio por volumen, para todos, desde min_quantity. Sin unidad: en la del producto.
CREATE TABLE product_prices (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id    BIGINT NOT NULL REFERENCES companies(id),
    product_id    BIGINT NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    sale_unit_id  BIGINT REFERENCES product_sale_units(id) ON DELETE CASCADE,
    price_list_id BIGINT REFERENCES price_lists(id) ON DELETE CASCADE,
    min_quantity  NUMERIC(14,3) NOT NULL DEFAULT 0 CONSTRAINT ck_product_prices_min CHECK (min_quantity >= 0),
    price         NUMERIC(14,2) NOT NULL CONSTRAINT ck_product_prices_price CHECK (price > 0),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_product_prices_kind CHECK (price_list_id IS NOT NULL OR min_quantity > 0)
);
CREATE UNIQUE INDEX uq_product_prices ON product_prices
    (product_id, COALESCE(sale_unit_id, 0), COALESCE(price_list_id, 0), min_quantity);
CREATE INDEX ix_product_prices_company ON product_prices (company_id, product_id);
CREATE INDEX ix_product_prices_list ON product_prices (price_list_id) WHERE price_list_id IS NOT NULL;
CREATE INDEX ix_product_prices_unit ON product_prices (sale_unit_id) WHERE sale_unit_id IS NOT NULL;
--rollback DROP TABLE product_prices;

--changeset erp_maya:147-client-price-list
--comment: La lista con que se le vende al cliente. Nulo = precio público, como todos hasta hoy.
ALTER TABLE clients ADD COLUMN price_list_id BIGINT REFERENCES price_lists(id);
CREATE INDEX ix_clients_price_list ON clients (price_list_id) WHERE price_list_id IS NOT NULL;
--rollback ALTER TABLE clients DROP COLUMN price_list_id;

--changeset erp_maya:147-user-tours
--comment: El recorrido de Listas de precios no les sale solo a quienes ya usaban el sistema.
INSERT INTO user_tours (user_id, tour, company_id, status)
SELECT u.id, r.tour, u.company_id, 'previous'
FROM users u CROSS JOIN (VALUES ('pricelists')) AS r (tour)
ON CONFLICT (user_id, tour) DO NOTHING;
--rollback DELETE FROM user_tours WHERE tour = 'pricelists' AND status = 'previous';
