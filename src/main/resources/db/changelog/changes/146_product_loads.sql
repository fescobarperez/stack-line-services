--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Carga del catálogo: miles de productos desde un Excel o CSV de la empresa.
--
-- Primero se revisa el archivo y queda aquí lo que se haría con cada fila; al
-- aceptarlo se guarda por bloques. `saved_at` dice hasta dónde llegó: si se corta,
-- se sigue desde ahí sin repetir nada. Diseño: docs/ferreteria/PLAN.md, entrega 3.
--
-- No es la 070 (catalog_import_*): esa compara el catálogo de un proveedor con el propio.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:146-product-loads
--comment: Una carga y la sucursal donde entra su existencia inicial. opening_value es lo que suma esa existencia: lo estimado al revisar y, ya guardada, lo que quedó en su partida.
CREATE TABLE product_loads (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id     BIGINT NOT NULL REFERENCES companies(id),
    branch_id      BIGINT NOT NULL REFERENCES branches(id),
    user_id        BIGINT REFERENCES users(id),
    file_name      VARCHAR(200) NOT NULL,
    status         VARCHAR(10) NOT NULL DEFAULT 'review' CONSTRAINT ck_product_loads_status CHECK (status IN ('review', 'saving', 'done')),
    new_categories JSONB NOT NULL DEFAULT '[]',
    new_units      JSONB NOT NULL DEFAULT '[]',
    opening_value  NUMERIC(14,2) NOT NULL DEFAULT 0,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at    TIMESTAMPTZ
);
CREATE INDEX ix_product_loads_company ON product_loads (company_id, id DESC);
--rollback DROP TABLE product_loads;

--changeset erp_maya:146-product-load-rows
--comment: Cada fila como venía en el archivo, qué se hace con ella y por qué no se pudo. note es un aviso que no impide guardarla.
CREATE TABLE product_load_rows (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id       BIGINT NOT NULL REFERENCES companies(id),
    load_id          BIGINT NOT NULL REFERENCES product_loads(id) ON DELETE CASCADE,
    row_number       INTEGER NOT NULL,
    cells            JSONB NOT NULL,
    action           VARCHAR(10) NOT NULL CONSTRAINT ck_product_load_rows_action CHECK (action IN ('create', 'update', 'same', 'error')),
    product_id       BIGINT REFERENCES products(id) ON DELETE SET NULL,
    message          TEXT,
    note             TEXT,
    opening_quantity NUMERIC(14,3),
    stock_skipped    BOOLEAN NOT NULL DEFAULT FALSE,
    saved_at         TIMESTAMPTZ
);
CREATE UNIQUE INDEX uq_product_load_rows ON product_load_rows (load_id, row_number);
CREATE INDEX ix_product_load_rows_action ON product_load_rows (load_id, action, row_number);
CREATE INDEX ix_product_load_rows_product ON product_load_rows (product_id);
--rollback DROP TABLE product_load_rows;
