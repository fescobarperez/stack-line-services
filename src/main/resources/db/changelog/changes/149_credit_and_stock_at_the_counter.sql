--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Punto de venta: vender al crédito y decidir qué pasa sin existencia.
--
-- Nadie nota nada hasta activarlo en Configuración → Punto de venta: sin
-- guardar, `pos.credit_enabled` es falso y `pos.stock_policy` es «avisar», que
-- vende igual y deja la existencia en negativo, como siempre.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:149-stock-authorization
--comment: Tipo de autorización «Venta sin existencia» en las empresas ya creadas (las nuevas lo traen de AuthorizationDefaults).
WITH nuevos AS (
    INSERT INTO authorization_types (company_id, code, name, description, resolution_mode)
    SELECT c.id, 'pos_no_stock', 'Venta sin existencia',
           'Vender en el punto de venta más de lo que hay en la sucursal. Solo se pide si Configuración → Punto de venta dice «Pedir autorización».',
           'both'
    FROM companies c
    WHERE NOT EXISTS (
        SELECT 1 FROM authorization_types t
        WHERE t.company_id = c.id AND t.code = 'pos_no_stock')
    RETURNING id, company_id
)
INSERT INTO authorization_rules (company_id, type_id, unit, min_value, max_value, level_id)
SELECT n.company_id, n.id, 'percent', 0, NULL, l.id
FROM nuevos n
JOIN authorization_levels l ON l.company_id = n.company_id AND l.code = 'supervisor';
-- No se deshace: puede haber solicitudes que ya la usan.
--rollback SELECT 1;

--changeset erp_maya:149-shift-credit-sales
--comment: Lo vendido al crédito en el turno. Va aparte de las ventas: de eso no entró dinero.
ALTER TABLE cash_registers ADD COLUMN sales_credit NUMERIC(14,2) NOT NULL DEFAULT 0;
COMMENT ON COLUMN cash_registers.sales_credit IS 'Vendido al crédito en el turno. Informativo: no está en sales_total ni en el efectivo esperado.';
--rollback ALTER TABLE cash_registers DROP COLUMN sales_credit;
