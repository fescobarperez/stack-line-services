--liquibase formatted sql

--changeset erp_maya:155-first-invoice-designs
--comment: Los primeros diseños del catálogo: con el estándar, uno por cada papel y base. Publicados y sin habilitar a ninguna empresa.
-- companyColor: sale con el color de la empresa; el de aquí es para la que no tiene uno. Si la consola ya usó un nombre, se respeta el suyo.
WITH nuevos (name, paper, base, options) AS (VALUES
    ('Rollo con logo', 'roll_80', 'modern',
     '{"color": "#222222", "companyColor": false, "logo": true, "productCode": false, "discountColumn": false, "payment": true, "cashier": true, "signature": false}'::jsonb),
    ('Carta clásica', 'letter', 'classic',
     '{"color": "#1f3a5f", "companyColor": true, "logo": true, "productCode": true, "discountColumn": true, "payment": true, "cashier": true, "signature": false}'::jsonb),
    ('Carta moderna', 'letter', 'modern',
     '{"color": "#893149", "companyColor": true, "logo": true, "productCode": false, "discountColumn": true, "payment": true, "cashier": true, "signature": false}'::jsonb),
    ('Carta con franja', 'letter', 'band',
     '{"color": "#1d6b57", "companyColor": true, "logo": true, "productCode": false, "discountColumn": true, "payment": true, "cashier": true, "signature": true}'::jsonb),
    ('Media carta', 'half_letter', 'classic',
     '{"color": "#333333", "companyColor": true, "logo": true, "productCode": false, "discountColumn": true, "payment": true, "cashier": true, "signature": false}'::jsonb),
    ('Media carta moderna', 'half_letter', 'modern',
     '{"color": "#2f5d7c", "companyColor": true, "logo": true, "productCode": false, "discountColumn": true, "payment": true, "cashier": true, "signature": false}'::jsonb),
    ('Media carta con franja', 'half_letter', 'band',
     '{"color": "#9a5b13", "companyColor": true, "logo": true, "productCode": false, "discountColumn": true, "payment": true, "cashier": true, "signature": false}'::jsonb)
), creados AS (
    INSERT INTO invoice_designs (name, status, paper, base, options, updated_by)
    SELECT name, 'published', paper, base, options, 'Stackline' FROM nuevos
    ON CONFLICT (lower(name)) DO NOTHING
    RETURNING id, paper, base, options, updated_by
)
INSERT INTO invoice_design_versions (design_id, version, paper, base, options, published_by)
SELECT id, 1, paper, base, options, updated_by FROM creados;
--rollback DELETE FROM invoice_design_versions v USING invoice_designs d WHERE d.id = v.design_id AND v.published_by = 'Stackline' AND NOT d.standard;
--rollback DELETE FROM invoice_designs d WHERE d.updated_by = 'Stackline' AND NOT d.standard AND NOT EXISTS (SELECT 1 FROM invoice_design_versions v WHERE v.design_id = d.id);
