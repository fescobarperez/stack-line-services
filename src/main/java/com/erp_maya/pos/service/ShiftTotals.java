package com.erp_maya.pos.service;

import com.erp_maya.pos.domain.CashRegister;

import java.math.BigDecimal;

/**
 * Lo que una devolución le hace a los totales de un turno.
 *
 * El efectivo devuelto va a `refunds`, que es lo que el arqueo le resta a la
 * gaveta; lo vendido no se toca, para que se vean las dos cosas. Por otro medio
 * no sale nada de la gaveta: se resta de las ventas de ese medio, igual que lo
 * hace el corte de la terminal de tarjetas.
 */
public final class ShiftTotals {

    private ShiftTotals() {}

    /** `total` positivo devuelve; negativo deshace una devolución anulada. */
    public static void devolver(CashRegister r, String medio, BigDecimal total) {
        BigDecimal efectivo = SalePaymentRules.porMedio(medio, total).get(SalePaymentRules.EFECTIVO);
        BigDecimal tarjeta = SalePaymentRules.porMedio(medio, total).get(SalePaymentRules.TARJETA);
        if (efectivo.signum() != 0) {
            r.setRefunds(nn(r.getRefunds()).add(efectivo));
            return;
        }
        r.setSalesTotal(nn(r.getSalesTotal()).subtract(total));
        r.setSalesCard(nn(r.getSalesCard()).subtract(tarjeta));
    }

    private static BigDecimal nn(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
}
