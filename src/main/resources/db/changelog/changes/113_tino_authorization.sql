--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Autorización de lo que TINO propone por encima de su tope.
--
-- Reutiliza el motor genérico (036): un tipo más y su regla, sin código
-- nuevo de autorizaciones. Igual que el sobrecosto de proyecto, lo que se
-- evalúa es un porcentaje: cuánto del tope de TINO usaría la operación.
-- Pasar del 100 % pide a un Supervisor. La empresa puede agregar bandas
-- (por ejemplo, más del 300 % pide Gerente) o un umbral por monto.
--
-- Solo por bandeja: TINO no pide la credencial de nadie en el chat.
--
-- Las empresas dadas de alta después de 035/036 nacieron sin niveles de
-- autorización; sin niveles no hay regla posible. Se les siembra el juego
-- por defecto, sin tocar a las que ya tienen.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:113-authorization-levels-missing
--comment: Niveles por defecto para las empresas que no tienen ninguno.
INSERT INTO authorization_levels (company_id, code, name, rank)
SELECT c.id, v.code, v.name, v.rank
FROM companies c
CROSS JOIN (VALUES
    ('operativo',  'Operativo',  0),
    ('supervisor', 'Supervisor', 1),
    ('gerente',    'Gerente',    2),
    ('direccion',  'Dirección',  3)
) AS v(code, name, rank)
WHERE NOT EXISTS (SELECT 1 FROM authorization_levels l WHERE l.company_id = c.id);
--rollback SELECT 1;

--changeset erp_maya:113-tino-operation-type
--comment: Tipo para las escrituras de TINO que pasan su tope.
INSERT INTO authorization_types (company_id, code, name, description, resolution_mode)
SELECT c.id, 'tino_operation', 'Operación de TINO sobre su tope',
       'Un cobro, pago u otra operación que TINO dejó lista y que supera el tope que tiene concedido. Quien la pidió la registra cuando un superior la aprueba.',
       'tray'
FROM companies c
WHERE NOT EXISTS (
    SELECT 1 FROM authorization_types t
    WHERE t.company_id = c.id AND t.code = 'tino_operation');
--rollback DELETE FROM authorization_types WHERE code = 'tino_operation';

--changeset erp_maya:113-tino-operation-rule
--comment: Por encima del 100 % del tope de TINO la aprueba un Supervisor.
INSERT INTO authorization_rules (company_id, type_id, unit, min_value, max_value, level_id)
SELECT t.company_id, t.id, 'percent', 100, NULL, l.id
FROM authorization_types t
JOIN authorization_levels l ON l.company_id = t.company_id AND l.code = 'supervisor'
WHERE t.code = 'tino_operation'
  AND NOT EXISTS (SELECT 1 FROM authorization_rules r WHERE r.type_id = t.id);
--rollback DELETE FROM authorization_rules WHERE type_id IN (SELECT id FROM authorization_types WHERE code = 'tino_operation');
