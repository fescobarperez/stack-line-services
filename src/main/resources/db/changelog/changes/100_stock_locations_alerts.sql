--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Ubicaciones dentro de la sucursal, mínimos por ubicación y alertas por
-- insumo.
--
--   stock_locations        consultorios (u otros puntos) de una sucursal con
--                          existencias propias. La bodega de la sucursal no
--                          es una fila: es location_id NULL, y ahí sigue todo
--                          lo que ya había. Un consultorio se reabastece
--                          desde la bodega con un movimiento interno.
--   product_stock / stock_movements.location_id
--                          dónde está cada saldo y de dónde entró o salió
--                          cada movimiento. El único del saldo pasa a ser
--                          (producto, sucursal, ubicación, lote).
--   product_stock_levels   mínimo y punto de reorden de un producto en una
--                          sucursal y ubicación. Un producto sin filas sigue
--                          con su mínimo general (products.min_stock).
--   products.expiry_*_days anticipación propia del insumo para el semáforo de
--                          vencimiento; nula, la de la empresa.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:100-stock-locations
--comment: Ubicaciones con existencias propias dentro de una sucursal.
CREATE TABLE stock_locations (
    id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id         BIGINT        NOT NULL REFERENCES companies (id),
    branch_id          BIGINT        NOT NULL REFERENCES branches (id),
    name               VARCHAR(80)   NOT NULL,
    kind               VARCHAR(12)   NOT NULL DEFAULT 'consultorio',
    salud_resource_id  BIGINT        REFERENCES salud_resources (id),
    active             BOOLEAN       NOT NULL DEFAULT TRUE,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_stock_locations_name UNIQUE (company_id, branch_id, name),
    CONSTRAINT ck_stock_locations_kind CHECK (kind IN ('consultorio', 'bodega', 'otro')),
    CONSTRAINT ck_stock_locations_name CHECK (btrim(name) <> '')
);
CREATE INDEX ix_stock_locations_branch ON stock_locations (company_id, branch_id);

ALTER TABLE product_stock ADD COLUMN location_id BIGINT REFERENCES stock_locations (id);
ALTER TABLE product_stock DROP CONSTRAINT uq_product_stock;
CREATE UNIQUE INDEX uq_product_stock_location
    ON product_stock (company_id, product_id, branch_id, COALESCE(location_id, 0), batch);

ALTER TABLE stock_movements ADD COLUMN location_id BIGINT REFERENCES stock_locations (id);
CREATE INDEX ix_stock_movements_location ON stock_movements (location_id);

COMMENT ON COLUMN stock_movements.movement_type IS
    'sale | sale_void | reception | transfer | adjustment | return | project_consumption | expiry_writeoff | relocation';
--rollback DROP INDEX ix_stock_movements_location; ALTER TABLE stock_movements DROP COLUMN location_id; DROP INDEX uq_product_stock_location; ALTER TABLE product_stock ADD CONSTRAINT uq_product_stock UNIQUE (company_id, product_id, branch_id, batch); ALTER TABLE product_stock DROP COLUMN location_id; DROP TABLE stock_locations;

--changeset erp_maya:100-stock-locations-consultorios
--comment: Cada consultorio de Salud con sucursal nace como ubicación; se puede desactivar.
INSERT INTO stock_locations (company_id, branch_id, name, kind, salud_resource_id)
SELECT company_id, branch_id, name, 'consultorio', id
  FROM salud_resources
 WHERE kind = 'consultorio' AND branch_id IS NOT NULL AND active
ON CONFLICT (company_id, branch_id, name) DO NOTHING;
--rollback DELETE FROM stock_locations WHERE salud_resource_id IS NOT NULL;

--changeset erp_maya:100-product-expiry-days
--comment: Anticipación propia del insumo para el semáforo de vencimiento.
ALTER TABLE products ADD COLUMN expiry_critical_days INTEGER;
ALTER TABLE products ADD COLUMN expiry_warning_days INTEGER;
ALTER TABLE products ADD CONSTRAINT ck_products_expiry_days
    CHECK ((expiry_critical_days IS NULL OR expiry_critical_days >= 0)
       AND (expiry_warning_days IS NULL OR expiry_warning_days >= 0));
--rollback ALTER TABLE products DROP CONSTRAINT ck_products_expiry_days; ALTER TABLE products DROP COLUMN expiry_warning_days; ALTER TABLE products DROP COLUMN expiry_critical_days;

--changeset erp_maya:100-product-stock-levels
--comment: Mínimo y punto de reorden por producto, sucursal y ubicación.
CREATE TABLE product_stock_levels (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id   BIGINT         NOT NULL REFERENCES companies (id),
    product_id   BIGINT         NOT NULL REFERENCES products (id) ON DELETE CASCADE,
    branch_id    BIGINT         NOT NULL REFERENCES branches (id),
    location_id  BIGINT         REFERENCES stock_locations (id),
    min_qty      NUMERIC(14,3)  NOT NULL DEFAULT 0,
    reorder_qty  NUMERIC(14,3),
    CONSTRAINT ck_stock_levels_min CHECK (min_qty >= 0),
    CONSTRAINT ck_stock_levels_reorder CHECK (reorder_qty IS NULL OR reorder_qty >= min_qty)
);
CREATE UNIQUE INDEX uq_product_stock_levels
    ON product_stock_levels (company_id, product_id, branch_id, COALESCE(location_id, 0));
--rollback DROP TABLE product_stock_levels;
