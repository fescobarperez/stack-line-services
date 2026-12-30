--liquibase formatted sql

--changeset erp_maya:152-sale-origin
--comment: De qué parte del ERP salió la factura. De eso depende con qué diseño se imprime.
ALTER TABLE sales ADD COLUMN origin VARCHAR(12) NOT NULL DEFAULT 'pos';
ALTER TABLE sales ADD CONSTRAINT ck_sales_origin CHECK (origin IN ('pos', 'salud', 'proyectos'));
COMMENT ON COLUMN sales.origin IS 'Quién emitió: pos (la caja), salud (Caja clínica) o proyectos. Una nota lleva el del documento que modifica.';

-- Las que ya están: la de un proyecto lo dice, y la de la clínica se reconoce desde sus tablas.
UPDATE sales SET origin = 'proyectos' WHERE project_id IS NOT NULL;
UPDATE sales SET origin = 'salud' WHERE id IN (
    SELECT sale_id FROM salud_charges          WHERE sale_id IS NOT NULL
    UNION SELECT sale_id FROM salud_charge_groups    WHERE sale_id IS NOT NULL
    UNION SELECT sale_id FROM salud_credits          WHERE sale_id IS NOT NULL
    UNION SELECT sale_id FROM salud_patient_packages WHERE sale_id IS NOT NULL);
UPDATE sales n SET origin = o.origin
FROM sales o
WHERE o.id = n.related_sale_id AND o.company_id = n.company_id AND n.origin <> o.origin;
--rollback ALTER TABLE sales DROP COLUMN origin;
