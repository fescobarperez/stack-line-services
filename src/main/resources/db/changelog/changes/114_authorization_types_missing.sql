--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Tipos de autorización que faltan en las empresas ya creadas.
--
-- 036, 043 y 048 sembraron el descuento del POS y los de proyectos en las
-- empresas que existían ese día; las que se dieron de alta después nacieron
-- sin ellos. Sin el tipo, evaluar responde 404 y la operación se bloquea
-- aunque no pase ningún umbral: ni un descuento del 1 % se puede cobrar.
--
-- Son los mismos tipos y umbrales de AuthorizationDefaults, que ya usan las
-- empresas nuevas. Las reglas se crean solo para los tipos que se agregan
-- aquí: si una empresa ya tenía el tipo, lo que haya ajustado o quitado se
-- queda como está.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:114-authorization-types-missing
--comment: Descuento del POS, sobrecosto y facturación de proyecto donde falten, con sus reglas.
WITH nuevos AS (
    INSERT INTO authorization_types (company_id, code, name, description, resolution_mode)
    SELECT c.id, v.code, v.name, v.description, 'both'
    FROM companies c
    CROSS JOIN (VALUES
        ('pos_discount', 'Descuento manual en POS',
         'Descuento de ingreso libre en el punto de venta. Los descuentos de promociones configuradas no requieren autorización.'),
        ('project_overrun', 'Sobrecosto de proyecto',
         'Un gasto que llevaría el costo del proyecto por encima de lo contratado con el cliente.'),
        ('project_overbill', 'Facturación sobre contrato',
         'Emitir un documento que lleva lo facturado por encima del monto contratado del proyecto.')
    ) AS v(code, name, description)
    WHERE NOT EXISTS (
        SELECT 1 FROM authorization_types t
        WHERE t.company_id = c.id AND t.code = v.code)
    RETURNING id, company_id, code
)
INSERT INTO authorization_rules (company_id, type_id, unit, min_value, max_value, level_id)
SELECT n.company_id, n.id, 'percent', b.min_value, b.max_value, l.id
FROM nuevos n
JOIN (VALUES
    ('pos_discount',     10,  30,   'supervisor'),
    ('pos_discount',     30,  NULL, 'gerente'),
    ('project_overrun',  90,  100,  'supervisor'),
    ('project_overrun',  100, NULL, 'gerente'),
    ('project_overbill', 100, NULL, 'gerente')
) AS b(code, min_value, max_value, level_code) ON b.code = n.code
JOIN authorization_levels l ON l.company_id = n.company_id AND l.code = b.level_code;
-- No se deshace: no hay cómo distinguir estos tipos de los que ya estaban.
--rollback SELECT 1;
