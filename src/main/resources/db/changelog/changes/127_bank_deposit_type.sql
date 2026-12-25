--liquibase formatted sql
-- ════════════════════════════════════════════════════════════════════════
-- El cobro a un cliente guardaba su entrada al banco como «deposit»; los demás
-- movimientos usan «deposito». Bancos lo mostraba en inglés y el filtro
-- «Depósito» no lo encontraba.
-- ════════════════════════════════════════════════════════════════════════

--changeset erp_maya:127-bank-deposit-type
--comment: Un solo nombre para el depósito. Solo cambia la etiqueta: ni montos ni saldos.
UPDATE bank_movements SET movement_type = 'deposito' WHERE movement_type = 'deposit';
--rollback SELECT 1;
