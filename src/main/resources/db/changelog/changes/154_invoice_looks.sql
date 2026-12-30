--liquibase formatted sql

--changeset erp_maya:154-invoice-looks
--comment: Con qué se imprimió cada factura. Cambiar el diseño, el logo, la dirección o un producto solo toca las nuevas.
CREATE TABLE company_invoice_logos (
    id          BIGSERIAL PRIMARY KEY,
    company_id  BIGINT       NOT NULL REFERENCES companies (id),
    source_url  TEXT         NOT NULL,
    image       BYTEA,
    width       INTEGER,
    height      INTEGER,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_company_invoice_logos UNIQUE (company_id, source_url)
);
COMMENT ON TABLE company_invoice_logos IS 'Los logos de cada empresa, en PNG y al tamaño del papel. Uno por dirección: subir otro logo crea otra fila.';
COMMENT ON COLUMN company_invoice_logos.image IS 'Vacío = no se puede leer (SVG o WEBP): las facturas salen sin logo.';

CREATE TABLE company_invoice_looks (
    id                 BIGSERIAL PRIMARY KEY,
    company_id         BIGINT       NOT NULL REFERENCES companies (id),
    design_version_id  BIGINT       NOT NULL REFERENCES invoice_design_versions (id),
    logo_id            BIGINT       REFERENCES company_invoice_logos (id),
    color              VARCHAR(7),
    footer             VARCHAR(400),
    trade_name         TEXT         NOT NULL,
    legal_name         TEXT         NOT NULL,
    nit                TEXT,
    address            TEXT,
    phone              TEXT,
    branch_name        TEXT,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX ix_company_invoice_looks ON company_invoice_looks (company_id, design_version_id);
COMMENT ON TABLE company_invoice_looks IS 'Lo que de verdad se imprime: diseño, logo, color, texto al pie y quién emite. No se modifica: varias facturas comparten la misma fila.';

ALTER TABLE sales ADD COLUMN invoice_look_id BIGINT REFERENCES company_invoice_looks (id);
COMMENT ON COLUMN sales.invoice_look_id IS 'Con qué salió impresa. No cambia después de emitida.';

ALTER TABLE sale_items ADD COLUMN product_name VARCHAR(200);
ALTER TABLE sale_items ADD COLUMN product_code VARCHAR(64);
COMMENT ON COLUMN sale_items.product_name IS 'Cómo se llamaba el producto el día de la venta. Vacío en un servicio: su nombre es concept.';

-- Las que ya están se quedan con lo que dicen hoy: el rollo estándar y los datos de la empresa de este momento.
UPDATE sale_items i SET product_name = p.name, product_code = p.sku FROM products p WHERE p.id = i.product_id;

CREATE TEMPORARY TABLE looks_iniciales ON COMMIT DROP AS
SELECT nextval(pg_get_serial_sequence('company_invoice_looks', 'id')) AS id, d.*
FROM (
    SELECT c.id AS company_id, b.id AS branch_id, b.name AS branch_name,
           coalesce(nullif(btrim(e.commercial_name), ''), nullif(btrim(aj.trade_name), ''), nullif(btrim(aj.legal_name), ''), c.name) AS trade_name,
           coalesce(nullif(btrim(aj.legal_name), ''), c.name) AS legal_name,
           coalesce(nullif(btrim(aj.nit), ''), nullif(btrim(c.nit), '')) AS nit,
           coalesce(nullif(btrim(b.address), ''), nullif(btrim(e.address), ''), nullif(btrim(aj.address), '')) AS address,
           coalesce(nullif(btrim(e.phone), ''), nullif(btrim(aj.phone), '')) AS phone
    FROM (SELECT DISTINCT company_id, branch_id FROM sales) s
    JOIN companies c ON c.id = s.company_id
    JOIN branches b ON b.id = s.branch_id
    LEFT JOIN establishments e ON e.id = b.establishment_id
    LEFT JOIN LATERAL (
        SELECT max(setting_value) FILTER (WHERE setting_key = 'company.trade_name') AS trade_name,
               max(setting_value) FILTER (WHERE setting_key = 'company.legal_name') AS legal_name,
               max(setting_value) FILTER (WHERE setting_key = 'company.nit')        AS nit,
               max(setting_value) FILTER (WHERE setting_key = 'company.address')    AS address,
               max(setting_value) FILTER (WHERE setting_key = 'company.phone')      AS phone
        FROM company_settings WHERE company_id = c.id) aj ON TRUE
) d;

INSERT INTO company_invoice_looks (id, company_id, design_version_id, trade_name, legal_name, nit, address, phone, branch_name)
SELECT l.id, l.company_id, v.id, l.trade_name, l.legal_name, l.nit, l.address, l.phone, l.branch_name
FROM looks_iniciales l
CROSS JOIN (SELECT v.id FROM invoice_design_versions v JOIN invoice_designs d ON d.id = v.design_id WHERE d.standard AND v.version = 1) v;

UPDATE sales s SET invoice_look_id = l.id
FROM looks_iniciales l
WHERE l.company_id = s.company_id AND l.branch_id = s.branch_id;
--rollback ALTER TABLE sale_items DROP COLUMN product_name, DROP COLUMN product_code;
--rollback ALTER TABLE sales DROP COLUMN invoice_look_id;
--rollback DROP TABLE company_invoice_looks;
--rollback DROP TABLE company_invoice_logos;
