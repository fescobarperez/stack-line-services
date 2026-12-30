--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Caja rápida: un solo buscador para todo y cantidades según el producto.
--
-- Cada producto guarda en `search_text` todo por lo que se le puede buscar
-- (nombre, SKU, marca, categoría, códigos de barras, código del proveedor y
-- descripción). Consultar cada tabla al buscar tardaba 116 ms con 15,000
-- productos; así, 3 ms. Diseño: docs/ferreteria/PLAN.md, entrega 1.
--
-- Va después de la 070 (supplier_catalog_items) en el master: la usa.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:144-product-brand-and-step
--comment: La marca, y de cuánto en cuánto se vende. Todo queda en 1: la caja solo vendía enteros.
ALTER TABLE products ADD COLUMN brand VARCHAR(80);
ALTER TABLE products ADD COLUMN sell_step NUMERIC(14,3) NOT NULL DEFAULT 1;
ALTER TABLE products ADD CONSTRAINT ck_products_sell_step CHECK (sell_step > 0);
ALTER TABLE products ADD COLUMN search_text TEXT NOT NULL DEFAULT '';
ALTER TABLE units_of_measure ADD COLUMN sell_step NUMERIC(14,3) NOT NULL DEFAULT 1;
ALTER TABLE units_of_measure ADD CONSTRAINT ck_uom_sell_step CHECK (sell_step > 0);
--rollback ALTER TABLE units_of_measure DROP COLUMN sell_step;
--rollback ALTER TABLE products DROP COLUMN search_text;
--rollback ALTER TABLE products DROP COLUMN sell_step;
--rollback ALTER TABLE products DROP COLUMN brand;

--changeset erp_maya:144-product-barcodes
--comment: Un producto puede tener varios códigos (cambian entre fabricantes); un código es de un solo producto de la empresa.
CREATE TABLE product_barcodes (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id BIGINT NOT NULL REFERENCES companies(id),
    product_id BIGINT NOT NULL REFERENCES products(id) ON DELETE CASCADE,
    code       VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX uq_product_barcodes_code ON product_barcodes (company_id, upper(code));
CREATE INDEX ix_product_barcodes_product ON product_barcodes (product_id);
--rollback DROP TABLE product_barcodes;

--changeset erp_maya:144-search-normalize splitStatements:false
--comment: Minúsculas, sin tildes ni comillas de pulgada, y cada medida de una sola forma: «2 x 4» = «2x4», «1 1/2» = «1-1/2» (así, buscar 1/2 no lo confunde). Se aplica igual a lo guardado y a lo que se busca.
CREATE FUNCTION search_normalize(texto TEXT) RETURNS TEXT LANGUAGE sql IMMUTABLE AS $$
    SELECT trim(regexp_replace(regexp_replace(regexp_replace(
        translate(lower(coalesce(texto, '')),
                  'áéíóúüàèìòùâêîôûäëïöñç×"''“”´`″′',
                  'aeiouuaeiouaeiouaeioncx        '),
        '(\d)\s*x\s*(?=\d)', '\1x', 'g'), '(?<![\d/])(\d+)[ -]+(?=\d+/\d)', '\1-', 'g'), '\s+', ' ', 'g'))
$$;
--rollback DROP FUNCTION search_normalize(TEXT);

--changeset erp_maya:144-product-search-text splitStatements:false
--comment: Todo por lo que se puede buscar un producto. Empieza por el nombre: la búsqueda lo usa para ordenar.
CREATE FUNCTION product_search_text(p_id BIGINT) RETURNS TEXT LANGUAGE sql STABLE AS $$
    SELECT search_normalize(concat_ws(' ',
        p.name, p.sku, p.brand,
        (WITH RECURSIVE rama AS (
            SELECT c.id, c.parent_id, c.name, 1 AS nivel FROM categories c WHERE c.id = p.category_id
            UNION ALL
            SELECT m.id, m.parent_id, m.name, r.nivel + 1 FROM categories m JOIN rama r ON m.id = r.parent_id WHERE r.nivel < 8)
         SELECT string_agg(rama.name, ' ' ORDER BY rama.nivel) FROM rama),
        (SELECT string_agg(b.code, ' ' ORDER BY b.id) FROM product_barcodes b WHERE b.product_id = p.id),
        (SELECT string_agg(concat_ws(' ', s.supplier_sku, s.manufacturer_part_number, s.gtin, s.brand), ' ')
           FROM (SELECT DISTINCT supplier_sku, manufacturer_part_number, gtin, brand
                   FROM supplier_catalog_items WHERE product_id = p.id AND active) s),
        p.description))
    FROM products p WHERE p.id = p_id
$$;
--rollback DROP FUNCTION product_search_text(BIGINT);

--changeset erp_maya:144-fill-search-text
--comment: Lo que ya existe, para que se encuentre desde el primer día.
UPDATE products SET search_text = product_search_text(id);
--rollback UPDATE products SET search_text = '';

--changeset erp_maya:144-sales-by-date
--comment: La caja abre con lo más vendido de los últimos 30 días; sin esto recorría todas las ventas de la empresa.
CREATE INDEX ix_sales_company_date ON sales (company_id, sale_date);
--rollback DROP INDEX ix_sales_company_date;
