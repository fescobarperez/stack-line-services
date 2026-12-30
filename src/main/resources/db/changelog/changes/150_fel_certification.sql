--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Factura electrónica con el certificador de verdad.
--
-- Nadie nota nada hasta activarlo en la consola, empresa por empresa: sin
-- `certify`, el DTE se sigue simulando como siempre.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:150-fel-documents-queue
--comment: Un DTE puede quedar por certificar: la venta ya no depende de que el certificador responda.
ALTER TABLE fel_documents
    ADD COLUMN mode            VARCHAR(12) NOT NULL DEFAULT 'simulado',
    ADD COLUMN reference       VARCHAR(36),
    ADD COLUMN attempts        INTEGER     NOT NULL DEFAULT 0,
    ADD COLUMN unanswered      BOOLEAN     NOT NULL DEFAULT false,
    ADD COLUMN last_error      VARCHAR(500),
    ADD COLUMN next_attempt_at TIMESTAMPTZ,
    ADD COLUMN sending_until   TIMESTAMPTZ,
    ADD COLUMN issuer_nit      VARCHAR(20),
    ADD COLUMN issuer_name     VARCHAR(200),
    ADD COLUMN phrases         VARCHAR(300),
    ADD COLUMN certifier_nit   VARCHAR(20),
    ADD COLUMN certifier_name  VARCHAR(200),
    ADD CONSTRAINT ck_fel_documents_mode CHECK (mode IN ('simulado', 'pruebas', 'produccion'));
COMMENT ON COLUMN fel_documents.mode IS 'Contra qué se certificó: simulado (no salió del ERP), pruebas o produccion.';
COMMENT ON COLUMN fel_documents.reference IS 'Identifica el documento ante el certificador: enviarlo dos veces no emite dos facturas.';
COMMENT ON COLUMN fel_documents.unanswered IS 'Se envió y no se sabe qué contestaron: puede estar certificado. No se descarta ni cambia de referencia hasta saberlo.';
COMMENT ON COLUMN fel_documents.last_error IS 'Por qué no se ha certificado, dicho por el certificador.';
COMMENT ON COLUMN fel_documents.sending_until IS 'Alguien lo está enviando; pasada esta hora se da por perdido y se puede volver a tomar.';
COMMENT ON COLUMN fel_documents.phrases IS 'Las frases de la SAT con que se emitió, para imprimirlas en el ticket.';
CREATE UNIQUE INDEX uq_fel_documents_reference ON fel_documents (reference) WHERE reference IS NOT NULL;
CREATE INDEX ix_fel_documents_pending ON fel_documents (next_attempt_at) WHERE status = 'pendiente';
--rollback DROP INDEX ix_fel_documents_pending;
--rollback DROP INDEX uq_fel_documents_reference;
--rollback ALTER TABLE fel_documents DROP CONSTRAINT ck_fel_documents_mode, DROP COLUMN mode, DROP COLUMN reference, DROP COLUMN attempts, DROP COLUMN unanswered, DROP COLUMN last_error, DROP COLUMN next_attempt_at, DROP COLUMN sending_until, DROP COLUMN issuer_nit, DROP COLUMN issuer_name, DROP COLUMN phrases, DROP COLUMN certifier_nit, DROP COLUMN certifier_name;

--changeset erp_maya:150-company-fel-issuer
--comment: Si la empresa certifica de verdad, y los datos del emisor que pide la SAT en cada factura.
ALTER TABLE company_fel_settings
    ADD COLUMN certify            BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN issuer_name        VARCHAR(100),
    ADD COLUMN isr_phrase         SMALLINT,
    ADD COLUMN iva_withholder     BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN establishment_code INTEGER,
    ADD COLUMN establishment_name VARCHAR(200),
    ADD COLUMN address            VARCHAR(100),
    ADD COLUMN postal_code        VARCHAR(10),
    ADD COLUMN municipality       VARCHAR(50),
    ADD COLUMN department         VARCHAR(50),
    ADD COLUMN final_consumer_max NUMERIC(14,2);
COMMENT ON COLUMN company_fel_settings.certify IS 'false = el certificador solo consulta NIT y los DTE se simulan.';
COMMENT ON COLUMN company_fel_settings.isr_phrase IS 'Escenario de la frase tipo 1 de la SAT: 1 = pagos trimestrales ISR, 2 = retención definitiva ISR.';
COMMENT ON COLUMN company_fel_settings.final_consumer_max IS 'Desde este total la factura exige NIT o DPI. Nulo = sin tope.';
--rollback ALTER TABLE company_fel_settings DROP COLUMN certify, DROP COLUMN issuer_name, DROP COLUMN isr_phrase, DROP COLUMN iva_withholder, DROP COLUMN establishment_code, DROP COLUMN establishment_name, DROP COLUMN address, DROP COLUMN postal_code, DROP COLUMN municipality, DROP COLUMN department, DROP COLUMN final_consumer_max;

--changeset erp_maya:150-establishment-place
--comment: La SAT pide la dirección completa del establecimiento que factura.
ALTER TABLE establishments
    ADD COLUMN postal_code  VARCHAR(10),
    ADD COLUMN municipality VARCHAR(50),
    ADD COLUMN department   VARCHAR(50);
--rollback ALTER TABLE establishments DROP COLUMN postal_code, DROP COLUMN municipality, DROP COLUMN department;
