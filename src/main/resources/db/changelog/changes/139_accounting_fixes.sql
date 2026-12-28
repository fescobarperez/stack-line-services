--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- Datos que dejaron los errores de Contabilidad corregidos en esta versión.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:139-bank-account-status
--comment: La pantalla guardaba «activa» y cobros, pagos y avisos buscan «active»: esas cuentas no salían en ninguno.
UPDATE bank_accounts SET status = 'active' WHERE lower(trim(status)) IN ('activa', 'activo');
UPDATE bank_accounts SET status = 'inactive' WHERE lower(trim(status)) IN ('inactiva', 'inactivo');
--rollback SELECT 1;

--changeset erp_maya:139-bank-book-balance
--comment: El saldo en libros se quedaba en el inicial. Es el mismo de la cuenta: el inicial más sus movimientos.
UPDATE bank_accounts SET book_balance = balance WHERE book_balance <> balance;
--rollback SELECT 1;

--changeset erp_maya:139-budget-status
--comment: «vigente» y «active» eran lo mismo. Los borradores que ya se usan se veían como vigentes: así quedan.
UPDATE budgets SET status = 'active' WHERE status = 'vigente';
UPDATE budgets b SET status = 'active'
WHERE b.status = 'draft' AND b.year <= EXTRACT(YEAR FROM (now() AT TIME ZONE 'America/Guatemala'))
  AND EXISTS (SELECT 1 FROM budget_lines l WHERE l.budget_id = b.id);
--rollback SELECT 1;
