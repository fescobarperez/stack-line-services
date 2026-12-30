--liquibase formatted sql

--changeset erp_maya:156-sale-fiscal-number
--comment: La serie y el número que la SAT le dio a cada factura: es con lo que el cliente la conoce y la pide.
ALTER TABLE sales ADD COLUMN fiscal_number VARCHAR(40);
COMMENT ON COLUMN sales.fiscal_number IS 'Serie-número del DTE (17629DA1-798639410). Nulo si no está certificada o es simulada; ahí se usa doc_number.';

-- Las que ya están certificadas de verdad, también si después se anularon.
UPDATE sales s SET fiscal_number = f.series || '-' || f.number
FROM fel_documents f
WHERE f.sale_id = s.id AND f.company_id = s.company_id AND f.mode <> 'simulado'
  AND f.status IN ('autorizado', 'anulado') AND f.series IS NOT NULL AND f.number IS NOT NULL;
--rollback ALTER TABLE sales DROP COLUMN fiscal_number;
