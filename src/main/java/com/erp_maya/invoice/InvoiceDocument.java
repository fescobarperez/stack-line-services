package com.erp_maya.invoice;

import com.erp_maya.pos.dto.SaleDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;

/**
 * La factura dibujada con un diseño. Es el único dibujo que hay: la pantalla lo muestra, la
 * impresora lo imprime y el PDF sale de aquí mismo.
 *
 * Por eso cada dibujo ({@link InvoiceRoll}, {@link InvoiceSheet}) se arma con tablas y sin nada
 * que openhtmltopdf no entienda (flexbox, grid, degradados), y tiene que ser XHTML bien formado.
 */
public final class InvoiceDocument {

    private InvoiceDocument() {}

    /** @param recibido con cuánto pagó en efectivo; no se guarda en la venta, así que solo lo sabe la caja al cobrar */
    public static String html(SaleDtos.Ticket t, InvoiceLook look, @Nullable BigDecimal recibido) {
        return enRollo(look) ? InvoiceRoll.html(t, look, recibido) : InvoiceSheet.html(t, look, recibido);
    }

    public static byte[] pdf(SaleDtos.Ticket t, InvoiceLook look) {
        return enRollo(look) ? InvoiceRoll.pdf(t, look) : InvoiceSheet.pdf(t, look);
    }

    private static boolean enRollo(InvoiceLook look) {
        return InvoiceStyle.ROLL_80.equals(look.style().paper());
    }
}
