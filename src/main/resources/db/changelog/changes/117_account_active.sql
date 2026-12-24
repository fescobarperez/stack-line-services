--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Cuentas contables suspendidas.
--
-- Una cuenta con movimientos no se puede borrar: se suspende. Conserva su
-- historia y sigue en los reportes, pero ninguna partida nueva la usa
-- hasta que se vuelva a habilitar. Las que ya existen quedan habilitadas.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:117-account-active
--comment: Cuenta contable habilitada o suspendida.
ALTER TABLE accounts ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE;
COMMENT ON COLUMN accounts.active IS 'FALSE = suspendida: no admite partidas nuevas.';
--rollback ALTER TABLE accounts DROP COLUMN active;
