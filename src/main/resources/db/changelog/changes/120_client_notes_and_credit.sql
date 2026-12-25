--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Clientes: notas internas, fecha de nacimiento y límite de crédito real.
--
-- La pantalla de Clientes pedía «Notas internas» desde siempre, pero no había
-- dónde guardarlas: se escribían y se perdían. La fecha de nacimiento es
-- opcional y sirve para el bono de cumpleaños de Fidelización.
--
-- El límite de crédito tampoco frenaba nada. Ahora una venta que lo pasa pide
-- autorización de un superior, con el mismo motor que el descuento del POS:
-- cada empresa ajusta los umbrales o lo apaga en Autorizaciones. Un límite de
-- cero sigue siendo «sin límite definido» y no frena.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:120-client-notes
--comment: Notas internas y fecha de nacimiento del cliente.
ALTER TABLE clients ADD COLUMN notes TEXT;
ALTER TABLE clients ADD COLUMN birth_date DATE;
COMMENT ON COLUMN clients.birth_date IS 'Opcional. La usa el bono de cumpleaños de Fidelización.';
--rollback ALTER TABLE clients DROP COLUMN birth_date; ALTER TABLE clients DROP COLUMN notes;

--changeset erp_maya:120-credit-limit-authorization
--comment: Tipo de autorización «Venta sobre el límite de crédito» en las empresas ya creadas (las nuevas lo traen de AuthorizationDefaults).
WITH nuevos AS (
    INSERT INTO authorization_types (company_id, code, name, description, resolution_mode)
    SELECT c.id, 'credit_limit', 'Venta sobre el límite de crédito',
           'Una venta al crédito que deja al cliente debiendo más que su límite. Los clientes con límite en cero no la piden.',
           'both'
    FROM companies c
    WHERE NOT EXISTS (
        SELECT 1 FROM authorization_types t
        WHERE t.company_id = c.id AND t.code = 'credit_limit')
    RETURNING id, company_id
)
INSERT INTO authorization_rules (company_id, type_id, unit, min_value, max_value, level_id)
SELECT n.company_id, n.id, 'percent', 100, NULL, l.id
FROM nuevos n
JOIN authorization_levels l ON l.company_id = n.company_id AND l.code = 'supervisor';
-- No se deshace: puede haber solicitudes que ya la usan.
--rollback SELECT 1;
