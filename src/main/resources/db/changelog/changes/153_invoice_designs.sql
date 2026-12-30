--liquibase formatted sql

--changeset erp_maya:153-invoice-designs
--comment: Catálogo de diseños de factura de la consola, cuáles puede usar cada empresa y en qué área.
CREATE TABLE invoice_designs (
    id          BIGSERIAL PRIMARY KEY,
    name        VARCHAR(80)  NOT NULL,
    status      VARCHAR(10)  NOT NULL DEFAULT 'draft',
    company_id  BIGINT       REFERENCES companies (id),
    standard    BOOLEAN      NOT NULL DEFAULT FALSE,
    paper       VARCHAR(20)  NOT NULL,
    base        VARCHAR(20)  NOT NULL,
    options     JSONB        NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by  VARCHAR(120),
    CONSTRAINT ck_invoice_designs_status CHECK (status IN ('draft', 'published', 'retired'))
);
CREATE UNIQUE INDEX uq_invoice_designs_name ON invoice_designs (lower(name));
CREATE UNIQUE INDEX uq_invoice_designs_standard ON invoice_designs (standard) WHERE standard;
COMMENT ON TABLE invoice_designs IS 'Diseños de factura. paper, base y options son lo que se está editando; lo que se imprime es la última versión.';
COMMENT ON COLUMN invoice_designs.company_id IS 'Hecho a la medida de esa empresa: no se habilita a otra. Vacío = para cualquiera.';
COMMENT ON COLUMN invoice_designs.standard IS 'El rollo de siempre: lo tienen todas las empresas y no se edita.';

CREATE TABLE invoice_design_versions (
    id            BIGSERIAL PRIMARY KEY,
    design_id     BIGINT       NOT NULL REFERENCES invoice_designs (id),
    version       INTEGER      NOT NULL,
    paper         VARCHAR(20)  NOT NULL,
    base          VARCHAR(20)  NOT NULL,
    options       JSONB        NOT NULL,
    published_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    published_by  VARCHAR(120),
    CONSTRAINT uq_invoice_design_versions UNIQUE (design_id, version)
);
COMMENT ON TABLE invoice_design_versions IS 'Cada publicación de un diseño. No se modifica ni se borra: hay facturas emitidas con ella.';

CREATE TABLE company_invoice_designs (
    id          BIGSERIAL PRIMARY KEY,
    company_id  BIGINT       NOT NULL REFERENCES companies (id),
    design_id   BIGINT       NOT NULL REFERENCES invoice_designs (id),
    enabled_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    enabled_by  VARCHAR(120),
    CONSTRAINT uq_company_invoice_designs UNIQUE (company_id, design_id)
);
CREATE INDEX ix_company_invoice_designs_design ON company_invoice_designs (design_id);
COMMENT ON TABLE company_invoice_designs IS 'Los diseños que la consola habilitó a cada empresa. El estándar no va aquí: lo tienen todas.';

-- Apunta a lo habilitado y no al catálogo: así no se puede asignar un diseño que la empresa no tiene.
CREATE TABLE company_invoice_assignments (
    id          BIGSERIAL PRIMARY KEY,
    company_id  BIGINT       NOT NULL REFERENCES companies (id),
    area        VARCHAR(12)  NOT NULL,
    design_id   BIGINT,
    footer      VARCHAR(400),
    updated_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_by  VARCHAR(120),
    CONSTRAINT uq_company_invoice_assignments UNIQUE (company_id, area),
    CONSTRAINT ck_company_invoice_assignments_area CHECK (area IN ('pos', 'salud', 'proyectos')),
    CONSTRAINT fk_company_invoice_assignments_enabled FOREIGN KEY (company_id, design_id)
        REFERENCES company_invoice_designs (company_id, design_id)
);
COMMENT ON TABLE company_invoice_assignments IS 'Con qué diseño salen las facturas nuevas de cada área (sales.origin). Sin fila o sin diseño: el estándar.';

INSERT INTO invoice_designs (name, status, standard, paper, base, options, updated_by)
VALUES ('Rollo estándar', 'published', TRUE, 'roll_80', 'classic',
        '{"color": "#222222", "companyColor": false, "logo": false, "productCode": false, "discountColumn": false, "payment": true, "cashier": true, "signature": false}',
        'Stackline');
INSERT INTO invoice_design_versions (design_id, version, paper, base, options, published_by)
SELECT id, 1, paper, base, options, updated_by FROM invoice_designs WHERE standard;
--rollback DROP TABLE company_invoice_assignments;
--rollback DROP TABLE company_invoice_designs;
--rollback DROP TABLE invoice_design_versions;
--rollback DROP TABLE invoice_designs;
