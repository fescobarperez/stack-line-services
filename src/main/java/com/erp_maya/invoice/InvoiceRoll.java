package com.erp_maya.invoice;

import com.erp_maya.invoice.InvoiceText.Dato;
import com.erp_maya.pos.dto.SaleDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;

import static com.erp_maya.invoice.InvoiceText.esc;
import static com.erp_maya.invoice.InvoiceText.noVacio;
import static com.erp_maya.invoice.InvoiceText.num;
import static com.erp_maya.invoice.InvoiceText.quetzales;

/** La factura en un rollo de 80 mm. La base clásica con las opciones del estándar es el ticket de siempre. */
final class InvoiceRoll {

    /** Más alto que cualquier venta: ahí se dibuja una vez para saber cuánto mide. Un PDF no admite más de 5,080 mm. */
    private static final int MAX_MM = 5000;

    private static final String ESTILO = """
            html, body { margin: 0; background: #fff; }
            body { padding: 16px 14px; color: #111; font-size: 11px; line-height: 1.43;
                   font-family: "IBM Plex Mono", "JetBrains Mono", ui-monospace, Menlo, monospace; }
            table { width: 100%; border-collapse: collapse; }
            td { padding: 0; vertical-align: top; }
            td.n { white-space: nowrap; padding-right: 8px; }
            td.d { text-align: right; word-wrap: break-word; }
            td.r { text-align: right; white-space: nowrap; padding-left: 8px; }
            .c { text-align: center; }
            .sep { border-top: 1px dashed #999; margin: 8px 0; }
            .raya { border-top: 1px solid #999; }
            .negocio { font-weight: bold; font-size: 14px; letter-spacing: 0.06em; }
            .datos { font-size: 10px; line-height: 1.5; }
            .anulada { font-weight: bold; font-size: 13px; letter-spacing: 0.1em; color: #b3261e; }
            .b td, .vence { font-weight: bold; }
            .vence { margin-top: 4px; }
            .det td { font-size: 9.5px; color: #555; padding-top: 2px; }
            .det + tr td { padding-top: 4px; }
            .total td { font-weight: bold; font-size: 13px; }
            .pago td { font-size: 9.5px; color: #555; }
            .pago td.n { padding-left: 8px; }
            .firma { border-top: 1px solid #111; margin: 48px 8px 8px; padding-top: 4px; font-size: 10px; text-align: center; }
            .fel { font-size: 9px; line-height: 1.5; }
            /* Lo que imprime un rollo de 80 mm; en una hoja más ancha queda como una tira al centro. */
            @media print { body { width: 72mm; margin: 0 auto; padding: 16px 0; line-height: normal; } }
            """;

    /** Letra corrida y rayas continuas. */
    private static final String MODERNO = """
            body { font-family: Helvetica, Arial, sans-serif; line-height: 1.5; }
            .sep, .raya { border-top: 1px solid #111; }
            .negocio { font-size: 17px; letter-spacing: 0; }
            .total td { font-size: 17px; }
            """;

    /** Donde imprime el rollo, para una «ANULADA» que el diseño puso en otra parte. */
    private static final String ZONA = """
            body { position: relative; }
            .zona { position: absolute; top: 0; bottom: 0; left: 4mm; right: 4mm; overflow: hidden; }
            @media print { .zona { left: 0; right: 0; } }
            """;
    private static final double ANCHO = 72;

    private static final String SEPARADOR = "<div class=\"sep\"></div>";

    private InvoiceRoll() {}

    /** Para verla e imprimirla: el rollo mide lo que ocupe. */
    static String html(SaleDtos.Ticket t, InvoiceLook look, @Nullable BigDecimal recibido) {
        InvoiceStyle s = look.style();
        return InvoiceStamp.suelta(t, s.options()) ? html(t, look, recibido, "auto", ZONA, InvoiceStamp.enRollo(t, s, ANCHO))
                : html(t, look, recibido, "auto", "", "");
    }

    /** En PDF: el papel hay que cortarlo a la medida, o queda medio rollo en blanco. */
    static byte[] pdf(SaleDtos.Ticket t, InvoiceLook look) {
        InvoiceStyle s = look.style();
        int alto = Math.min(MAX_MM, InvoicePdf.altoMm(html(t, look, null, MAX_MM + "mm", "", "")));
        return InvoicePdf.render(html(t, look, null, alto + "mm", ".zona { position: absolute; }\n",
                InvoiceStamp.suelta(t, s.options()) ? InvoiceStamp.html(t, s, (80 - ANCHO) / 2, ANCHO, alto) : ""));
    }

    private static String html(SaleDtos.Ticket t, InvoiceLook look, @Nullable BigDecimal recibido, String alto, String estilo, String sello) {
        InvoiceOptions o = look.style().options();
        StringBuilder sb = new StringBuilder(4096);
        sb.append("<!DOCTYPE html>\n<html lang=\"es\"><head><meta charset=\"UTF-8\"/><title>").append(esc(InvoiceText.titulo(t)))
          .append("</title><style>@page { size: 80mm ").append(alto).append("; margin: 0; }\n").append(ESTILO)
          .append(look.style().is(InvoiceStyle.MODERN) ? MODERNO : "").append(estilo).append("</style></head><body>");
        emisor(sb, t, o.logo() ? look.logo() : null);
        // Una venta anulada se sigue pudiendo imprimir (auditoría), pero que no
        // se confunda con un comprobante vigente.
        if (InvoiceText.anulada(t) && !InvoiceStamp.suelta(t, o)) {
            boolean marco = InvoiceStamp.conMarco(look.style());
            sb.append("<div class=\"aviso\">");
            if (marco) sb.append("<div style=\"border: 2px solid ").append(InvoiceStamp.ROJO).append("; padding: 4px\">");
            sb.append("<div class=\"c anulada\">").append(marco ? "ANULADA" : "*** ANULADA ***").append("</div>");
            if (InvoiceText.conMotivo(t, o)) sb.append("<div class=\"c fel\">Motivo: ").append(esc(t.voidReason())).append("</div>");
            sb.append(marco ? "</div>" : "").append(SEPARADOR).append("</div>");
        }
        encabezado(sb, t, o);
        sb.append(SEPARADOR);
        renglones(sb, t, o);
        sb.append(SEPARADOR).append("<table>");
        InvoiceText.sumas(t).forEach(d -> fila(sb, d));
        sb.append("</table>").append(SEPARADOR).append("<table><tr class=\"total\"><td>TOTAL</td><td class=\"r\">")
          .append(quetzales(t.total())).append("</td></tr></table>").append(SEPARADOR);
        cobro(sb, t, o, recibido);
        if (!InvoiceText.puntos(t).isEmpty()) {
            sb.append("<table>");
            InvoiceText.puntos(t).forEach(d -> fila(sb, d));
            sb.append("</table>").append(SEPARADOR);
        }
        sb.append("<div class=\"c fel\">").append(String.join("<br/>", InvoiceText.fiscal(t))).append("</div>");
        String pie = InvoiceText.pie(t, look);
        if (pie != null) sb.append(SEPARADOR).append("<div class=\"c fel\">").append(pie).append("</div>");
        return sb.append(sello).append("</body></html>").toString();
    }

    private static void emisor(StringBuilder sb, SaleDtos.Ticket t, @Nullable InvoiceLook.Logo logo) {
        if (logo != null) sb.append("<div class=\"c\" style=\"margin-bottom: 6px\">").append(logo.img(190, 70)).append("</div>");
        sb.append("<div class=\"c\"><div class=\"negocio\">").append(esc(t.companyName())).append("</div><div class=\"datos\">");
        for (String dato : InvoiceText.emisor(t)) sb.append("<div>").append(esc(dato)).append("</div>");
        sb.append("</div></div>").append(SEPARADOR);
    }

    private static void encabezado(StringBuilder sb, SaleDtos.Ticket t, InvoiceOptions o) {
        sb.append("<table>");
        boolean deLaSat = InvoiceText.conSerieYNumero(t);
        fila(sb, InvoiceText.nombreTipo(t.docType()), deLaSat ? "" : t.docNumber());
        // Aparte: el nombre de una nota es largo y le quitaría ancho al del cliente.
        sb.append("</table><table>");
        if (deLaSat) {
            fila(sb, "Serie", t.fel().series());
            fila(sb, "Número", t.fel().number());
        }
        if (t.saleDate() != null) fila(sb, "Fecha", InvoiceText.fecha(t.saleDate()));
        if (o.cashier() && noVacio(t.cashier())) fila(sb, "Cajero", t.cashier());
        fila(sb, "Cliente", t.clientName());
        fila(sb, "NIT", t.clientNit());
        // Una nota tiene que decir qué factura cambia; sin eso no sirve de comprobante.
        if (noVacio(t.relatedDocNumber())) fila(sb, "Modifica", t.relatedDocNumber());
        sb.append("</table>");
        if (noVacio(t.relatedDocNumber()) && noVacio(t.reason())) {
            sb.append("<div class=\"fel\">Motivo: ").append(esc(t.reason())).append("</div>");
        }
    }

    private static void renglones(StringBuilder sb, SaleDtos.Ticket t, InvoiceOptions o) {
        sb.append("<table><tr class=\"b\"><td>DESCRIPCIÓN</td><td class=\"r\">TOTAL</td></tr></table>")
          .append("<div class=\"sep raya\"></div><table>");
        for (SaleDtos.TicketLine l : t.lines()) {
            sb.append("<tr><td>").append(esc(l.description())).append("</td><td class=\"r\">")
              .append(quetzales(l.total())).append("</td></tr><tr class=\"det\"><td colspan=\"2\">");
            if (o.productCode() && noVacio(l.code())) sb.append(esc(l.code())).append(" · ");
            sb.append(num(l.quantity())).append(' ').append(esc(InvoiceText.unidad(l))).append(" x ").append(quetzales(l.unitPrice()));
            if (InvoiceText.conDescuento(l)) {
                sb.append(InvoiceText.esAnticipo(l) ? " · anticipo " : " · desc. ").append(quetzales(l.discount()));
            }
            sb.append("</td></tr>");
        }
        sb.append("</table>");
    }

    /** Cómo se pagó, cuándo vence y la firma. Con todo apagado no queda ni la raya. */
    private static void cobro(StringBuilder sb, SaleDtos.Ticket t, InvoiceOptions o, @Nullable BigDecimal recibido) {
        int antes = sb.length();
        if (o.payment()) {
            sb.append("<table>");
            InvoiceText.pago(t, recibido).forEach(d -> fila(sb, d));
            sb.append("</table>");
        }
        String vence = InvoiceText.vence(t);
        if (vence != null) sb.append("<div class=\"vence\">").append(vence).append("</div>");
        if (InvoiceText.conFirma(t, o)) sb.append("<div class=\"firma\">").append(esc(InvoiceText.firma(t))).append("</div>");
        if (sb.length() > antes) sb.append(SEPARADOR);
    }

    private static void fila(StringBuilder sb, Dato d) {
        if (d.detalle()) sb.append("<tr class=\"pago\"><td class=\"n\">").append(esc(d.nombre())).append("</td><td class=\"d\">").append(esc(d.valor())).append("</td></tr>");
        else fila(sb, d.nombre(), d.valor());
    }

    private static void fila(StringBuilder sb, String izq, String der) {
        sb.append("<tr><td class=\"n\">").append(esc(izq)).append("</td><td class=\"d\">").append(esc(der)).append("</td></tr>");
    }
}
