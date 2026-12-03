--liquibase formatted sql
-- ══════════════════════════════════════════════════════════════════════
-- Pago dividido (fase 2c de insumos clínicos): una venta de contado puede
-- pagarse con varias formas (Q 100 en efectivo y Q 85 con tarjeta).
--
--   sale_payments  cada forma de pago de la venta: medio, monto y número de
--                  autorización o referencia. Suman el total de la venta.
--                  Una venta sin filas se pagó toda con sales.payment_method,
--                  como siempre; con varias, sales.payment_method dice
--                  «mixto».
--
-- El turno de caja suma cada pago a su medio (el efectivo es lo que se
-- arquea) y la partida pos.venta.contado recibe además los montos por medio
-- (efectivo, tarjeta, transferencia, cheque) para que la plantilla mande
-- cada uno a su cuenta. La plantilla por defecto sigue usando el total.
-- ══════════════════════════════════════════════════════════════════════

--changeset erp_maya:103-sale-payments
--comment: Formas de pago de una venta (pago dividido).
CREATE TABLE sale_payments (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    company_id  BIGINT         NOT NULL REFERENCES companies (id),
    sale_id     BIGINT         NOT NULL REFERENCES sales (id),
    -- efectivo, tarjeta, transferencia o cheque
    method      VARCHAR(20)    NOT NULL,
    amount      NUMERIC(12, 2) NOT NULL,
    reference   VARCHAR(60),
    created_at  TIMESTAMPTZ    NOT NULL DEFAULT now(),
    CONSTRAINT ck_sale_payments_amount CHECK (amount > 0)
);
CREATE INDEX ix_sale_payments_sale ON sale_payments (sale_id);
--rollback DROP TABLE sale_payments;
