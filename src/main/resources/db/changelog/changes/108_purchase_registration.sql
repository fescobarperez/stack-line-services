--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Registro de compras desde la foto de la factura (asistente Tino).
--
-- agent_attachments: la imagen que el usuario adjunta en el chat del
--   asistente. Va en la base y no en el bucket de logos: es un documento de
--   la empresa y ese bucket sirve archivos públicos. El asistente la baja con
--   el token del usuario para leerla. Si se registra la compra queda ligada a
--   la factura como su respaldo; si no, vence y la limpieza la borra.
--
-- purchase_invoices: el desglose que trae la factura. `amount` sigue siendo
--   el total por pagar; ahora se guardan también la base, los impuestos (el
--   detalle en JSON: IVA, IDP…) y el número de autorización FEL.
--
-- El número de factura es único POR PROVEEDOR, no por empresa: dos
-- proveedores pueden tener una factura «A-123».
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:108-agent-attachments
CREATE TABLE agent_attachments (
    id                   BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id           BIGINT       NOT NULL REFERENCES companies (id),
    user_id              BIGINT,
    mime_type            VARCHAR(40)  NOT NULL,
    file_name            VARCHAR(160),
    size_bytes           INTEGER      NOT NULL,
    content              BYTEA        NOT NULL,
    purchase_invoice_id  BIGINT       REFERENCES purchase_invoices (id) ON DELETE SET NULL,
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at           TIMESTAMPTZ
);
CREATE INDEX ix_agent_attachments_company ON agent_attachments (company_id);
CREATE INDEX ix_agent_attachments_invoice ON agent_attachments (purchase_invoice_id);
CREATE INDEX ix_agent_attachments_expires ON agent_attachments (expires_at) WHERE expires_at IS NOT NULL;
--rollback DROP TABLE agent_attachments;

--changeset erp_maya:108-purchase-invoice-taxes
ALTER TABLE purchase_invoices ADD COLUMN subtotal NUMERIC(14, 2);
ALTER TABLE purchase_invoices ADD COLUMN tax_amount NUMERIC(14, 2);
ALTER TABLE purchase_invoices ADD COLUMN taxes_json TEXT;
ALTER TABLE purchase_invoices ADD COLUMN fel_authorization VARCHAR(80);
--rollback ALTER TABLE purchase_invoices DROP COLUMN fel_authorization;
--rollback ALTER TABLE purchase_invoices DROP COLUMN taxes_json;
--rollback ALTER TABLE purchase_invoices DROP COLUMN tax_amount;
--rollback ALTER TABLE purchase_invoices DROP COLUMN subtotal;

--changeset erp_maya:108-purchase-invoice-doc-per-supplier
ALTER TABLE purchase_invoices DROP CONSTRAINT uq_purchase_invoices_doc;
ALTER TABLE purchase_invoices ADD CONSTRAINT uq_purchase_invoices_supplier_doc UNIQUE (company_id, supplier_id, doc_number);
--rollback ALTER TABLE purchase_invoices DROP CONSTRAINT uq_purchase_invoices_supplier_doc;
--rollback ALTER TABLE purchase_invoices ADD CONSTRAINT uq_purchase_invoices_doc UNIQUE (company_id, doc_number);
