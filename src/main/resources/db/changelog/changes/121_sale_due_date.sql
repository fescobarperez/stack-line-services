--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- El vencimiento de una venta al crédito se fija al emitirla.
--
-- Se calculaba cada vez con el plazo que el cliente tuviera hoy: darle más
-- días a un cliente movía el vencimiento de todas sus facturas anteriores, y
-- quitárselos las volvía vencidas de golpe. Las que ya existen se quedan con
-- el vencimiento que muestran hoy.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:121-sale-due-date
--comment: Fecha de vencimiento de las ventas al crédito. Nulo en las de contado y en las notas de crédito.
ALTER TABLE sales ADD COLUMN due_date DATE;
UPDATE sales s
SET due_date = (s.sale_date AT TIME ZONE 'America/Guatemala')::date + COALESCE(c.payment_terms, 0)
FROM clients c
WHERE c.id = s.client_id AND s.is_credit AND s.doc_type NOT IN ('NCRE', 'NABN');
COMMENT ON COLUMN sales.due_date IS
    'Vencimiento de la venta al crédito: fecha de venta más el plazo que el cliente tenía ese día.';
--rollback ALTER TABLE sales DROP COLUMN due_date;
