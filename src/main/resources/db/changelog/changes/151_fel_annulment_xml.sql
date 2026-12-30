--liquibase formatted sql

--changeset erp_maya:151-fel-documents-annulment-xml
--comment: Anular emite otro documento firmado; el de la factura no dice que se anuló.
ALTER TABLE fel_documents ADD COLUMN annulment_xml TEXT;
COMMENT ON COLUMN fel_documents.annulment_xml IS 'El documento de anulación que firmó el certificador. Vacío si se anuló antes de guardarlo, o si el certificador ya no lo devolvió.';
--rollback ALTER TABLE fel_documents DROP COLUMN annulment_xml;
