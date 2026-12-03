--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Lotes y vencimientos.
--
-- product_stock ya traía `batch` y `expiry` desde la 003, pero nadie los
-- llenaba: la recepción de compras mandaba el lote vacío, el vencimiento no
-- lo escribía ningún código y el kárdex no guardaba el lote. Aquí nace el
-- maestro del lote y el kárdex aprende a registrarlo.
--
--   products.lot_control  none (como hasta ahora) · lot · lot_expiry. Solo
--                         los productos marcados cambian de comportamiento.
--   stock_lots            el lote de un producto: código, vencimiento y
--                         estado. Uno solo por código, aunque esté en varias
--                         sucursales: el vencimiento viaja con el lote.
--                         «Vencido» no es un estado: se calcula con la fecha.
--   product_stock.lot_id  el saldo por sucursal y lote. `batch` sigue siendo
--                         el código del lote para no romper el único actual.
--   stock_movements.lot_id  de qué lote entró o salió cada movimiento: la
--                         traza de un lote se lee de aquí.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:099-product-lot-control
--comment: Control de lotes por producto. Lo existente queda sin lotes: no cambia nada de lo que ya opera.
ALTER TABLE products ADD COLUMN lot_control VARCHAR(10) NOT NULL DEFAULT 'none';
ALTER TABLE products ADD CONSTRAINT ck_products_lot_control
    CHECK (lot_control IN ('none', 'lot', 'lot_expiry'));
--rollback ALTER TABLE products DROP CONSTRAINT ck_products_lot_control; ALTER TABLE products DROP COLUMN lot_control;

--changeset erp_maya:099-stock-lots
--comment: Maestro de lotes y su enlace con existencias y kárdex.
CREATE TABLE stock_lots (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id   BIGINT        NOT NULL REFERENCES companies (id),
    product_id   BIGINT        NOT NULL REFERENCES products (id),
    code         VARCHAR(40)   NOT NULL,
    expiry       DATE,
    status       VARCHAR(12)   NOT NULL DEFAULT 'activo',
    supplier_id  BIGINT        REFERENCES suppliers (id),
    notes        VARCHAR(300),
    created_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at   TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uq_stock_lots_code UNIQUE (company_id, product_id, code),
    CONSTRAINT ck_stock_lots_status CHECK (status IN ('activo', 'cuarentena', 'retirado')),
    CONSTRAINT ck_stock_lots_code CHECK (btrim(code) <> '')
);
CREATE INDEX ix_stock_lots_expiry ON stock_lots (company_id, expiry);

ALTER TABLE product_stock ADD COLUMN lot_id BIGINT REFERENCES stock_lots (id);
CREATE INDEX ix_product_stock_lot ON product_stock (lot_id);

ALTER TABLE stock_movements ADD COLUMN lot_id BIGINT REFERENCES stock_lots (id);
CREATE INDEX ix_stock_movements_lot ON stock_movements (lot_id);
CREATE INDEX ix_stock_movements_ref_product ON stock_movements (company_id, product_id, branch_id, ref_type, ref_id);

COMMENT ON COLUMN stock_movements.movement_type IS
    'sale | sale_void | reception | transfer | adjustment | return | project_consumption | expiry_writeoff';
--rollback DROP INDEX ix_stock_movements_ref_product; ALTER TABLE stock_movements DROP COLUMN lot_id; ALTER TABLE product_stock DROP COLUMN lot_id; DROP TABLE stock_lots;

--changeset erp_maya:099-stock-lots-backfill
--comment: Los pocos lotes que ya existían como texto (ajustes y consumos de proyecto) pasan al maestro.
INSERT INTO stock_lots (company_id, product_id, code, expiry)
SELECT company_id, product_id, btrim(batch), MIN(expiry)
  FROM product_stock
 WHERE btrim(batch) <> ''
 GROUP BY company_id, product_id, btrim(batch)
ON CONFLICT (company_id, product_id, code) DO NOTHING;

UPDATE product_stock ps
   SET lot_id = l.id
  FROM stock_lots l
 WHERE l.company_id = ps.company_id
   AND l.product_id = ps.product_id
   AND l.code = btrim(ps.batch)
   AND btrim(ps.batch) <> '';
--rollback UPDATE product_stock SET lot_id = NULL; DELETE FROM stock_lots;
