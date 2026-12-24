--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- El cierre contable pasa a ser un cierre de verdad.
--
-- Hasta ahora cerrar un período solo cambiaba su estado: no quedaba quién ni
-- cuándo, no se podía reabrir, y el resultado del año nunca llegaba al
-- capital. Además entraban partidas sin período, o con uno que no era el de su
-- fecha, a meses ya cerrados.
--
-- Ahora toda partida toma el período de su fecha (PeriodGuard), el cierre
-- revisa pendientes (PeriodClosingService) y el último mes del año traslada el
-- resultado a la cuenta de posting.retained_earnings.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:119-period-closing-trail
--comment: Quién y cuándo cerró o reabrió cada período por última vez. La historia completa queda en audit_log.
ALTER TABLE accounting_periods ADD COLUMN closed_at TIMESTAMPTZ;
ALTER TABLE accounting_periods ADD COLUMN closed_by BIGINT REFERENCES users (id);
ALTER TABLE accounting_periods ADD COLUMN reopened_at TIMESTAMPTZ;
ALTER TABLE accounting_periods ADD COLUMN reopened_by BIGINT REFERENCES users (id);
ALTER TABLE accounting_periods ADD COLUMN reopen_reason VARCHAR(500);
COMMENT ON COLUMN accounting_periods.closed_at IS 'Último cierre. Nulo en los cerrados antes de la 119.';
--rollback ALTER TABLE accounting_periods DROP COLUMN reopen_reason, DROP COLUMN reopened_by, DROP COLUMN reopened_at, DROP COLUMN closed_by, DROP COLUMN closed_at;

--changeset erp_maya:119-entries-period-by-date
--comment: Cada partida al período de su fecha. Los montos y las fechas no cambian; los reportes ya iban por fecha.
UPDATE journal_entries e
SET period_id = p.id, updated_at = now()
FROM accounting_periods p
WHERE p.company_id = e.company_id
  AND e.entry_date BETWEEN p.start_date AND p.end_date
  AND NOT EXISTS (
      SELECT 1 FROM accounting_periods q
      WHERE q.id = e.period_id AND e.entry_date BETWEEN q.start_date AND q.end_date);
--rollback SELECT 1;

--changeset erp_maya:119-equity-groups
--comment: Los niveles 1 a 3 del capital, en las empresas con el catálogo mínimo que no tienen ninguna cuenta de clase 3. Idempotente.
-- Mismas definiciones que DefaultPostingTemplates.GROUPS (Java).
INSERT INTO accounts (company_id, code, name, level, normal_balance, allows_entries)
SELECT c.id, g.code, g.name, g.level, g.saldo, FALSE
FROM companies c
CROSS JOIN (VALUES
    ('3',    'Patrimonio',            'credit', 1),
    ('31',   'Capital y resultados',  'credit', 2),
    ('3102', 'Resultados',            'credit', 3)
) AS g(code, name, saldo, level)
WHERE EXISTS (SELECT 1 FROM accounts d WHERE d.company_id = c.id AND d.code = '410101')
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = c.id AND a.code LIKE '3%');
--rollback SELECT 1;

--changeset erp_maya:119-equity-account
--comment: La cuenta a la que se traslada el resultado del año, colgada de 3102 Resultados. Idempotente.
INSERT INTO accounts (company_id, parent_id, level, normal_balance, allows_entries, code, name)
SELECT p.company_id, p.id, 4, 'credit', TRUE, '310201', 'Utilidades acumuladas'
FROM accounts p
WHERE p.code = '3102' AND p.level = 3
  AND EXISTS (SELECT 1 FROM accounts d WHERE d.company_id = p.company_id AND d.code = '410101')
  AND NOT EXISTS (SELECT 1 FROM accounts a WHERE a.company_id = p.company_id AND a.code = '310201');

UPDATE accounts a
SET parent_id = p.id, updated_at = now()
FROM accounts p
WHERE a.parent_id IS NULL
  AND a.code IN ('31', '3102')
  AND p.company_id = a.company_id
  AND p.level = a.level - 1
  AND p.code = CASE a.code WHEN '31' THEN '3' ELSE '31' END;

INSERT INTO company_settings (company_id, setting_key, setting_value, category)
SELECT a.company_id, 'posting.retained_earnings', CAST(a.id AS VARCHAR), 'accounting'
FROM accounts a
WHERE a.code = '310201' AND a.allows_entries AND a.active
  AND NOT EXISTS (
      SELECT 1 FROM company_settings s
      WHERE s.company_id = a.company_id AND s.setting_key = 'posting.retained_earnings');
--rollback DELETE FROM company_settings WHERE setting_key = 'posting.retained_earnings';
