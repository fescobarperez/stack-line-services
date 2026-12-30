package com.erp_maya.invoice;

import com.erp_maya.invoice.InvoiceText.Dato;
import com.erp_maya.pos.dto.SaleDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import static com.erp_maya.invoice.InvoiceText.esc;
import static com.erp_maya.invoice.InvoiceText.noVacio;
import static com.erp_maya.invoice.InvoiceText.num;
import static com.erp_maya.invoice.InvoiceText.quetzales;

/** La factura en carta o media carta. Si no cabe sigue en otra hoja, con los títulos repetidos y las hojas numeradas. */
final class InvoiceSheet {

    private static final String ESTILO = """
            html, body { margin: 0; background: #fff; }
            body { color: #1c1c1c; font-family: Helvetica, Arial, sans-serif; font-size: 12px; line-height: 1.4; }
            table { width: 100%; border-collapse: collapse; }
            td, th { padding: 0; vertical-align: top; text-align: left; font-weight: normal; }
            .r { text-align: right; }
            .n { white-space: nowrap; }
            .m { color: #666; }
            .junto { page-break-inside: avoid; }
            .negocio { font-size: 19px; font-weight: bold; line-height: 1.25; }
            .tipo { font-size: 19px; font-weight: bold; line-height: 1.25; }
            .logo { width: 1px; padding-right: 16px; }
            .logo img { display: block; }
            .raya { font-size: 0; line-height: 0; margin: 12px 0; }
            .anulada { border: 2px solid #b3261e; color: #b3261e; text-align: center; padding: 6px; margin-bottom: 12px; }
            .anulada b { font-size: 17px; letter-spacing: 0.1em; }
            .cliente { margin-bottom: 14px; border-collapse: separate; border-spacing: 0; }
            .cliente td { padding: 9px 12px; }
            .cliente b { font-size: 14px; }
            .items, .hojas { -fs-table-paginate: paginate; }
            .items thead, .hojas thead { display: table-header-group; }
            .zona { position: fixed; }
            .items tr { page-break-inside: avoid; }
            .items th { font-size: 10px; font-weight: bold; letter-spacing: 0.04em; padding: 7px; }
            .items td { padding: 7px; border-bottom: 1px solid #ddd; }
            .items .nota { font-size: 10px; color: #666; }
            .cierre { margin-top: 14px; }
            .cierre { padding: 0 7px; border-collapse: separate; border-spacing: 0; }
            .cierre td.izq { padding-right: 28px; }
            .cierre .suma { width: 263px; }
            .cierre .detalle td { font-size: 10.5px; color: #666; }
            .cierre .detalle td.izq { padding-left: 10px; }
            .total td { font-size: 17px; font-weight: bold; padding-top: 6px; }
            .vence { font-weight: bold; margin-top: 4px; }
            .bloque { margin-top: 10px; }
            .firma { border-top: 1px solid #1c1c1c; width: 280px; margin: 56px auto 0; padding-top: 4px; text-align: center; }
            .fel { border-top: 1px solid #bbb; margin-top: 18px; padding-top: 9px; font-size: 10px; color: #333; }
            """;
    private static final String ESTILO_MEDIA = """
            body { font-size: 11px; }
            .negocio, .tipo { font-size: 16px; }
            .raya { margin: 7px 0; }
            .cliente { margin-bottom: 8px; }
            .cliente td { padding: 5px 10px; }
            .items th, .items td { padding: 4px 6px; }
            .cierre { margin-top: 8px; padding: 0 6px; }
            .firma { margin-top: 32px; }
            .fel { margin-top: 9px; padding-top: 6px; font-size: 9px; }
            .anulada { padding: 3px; margin-bottom: 8px; }
            """;

    /** Sin esto el navegador imprime la franja y los títulos sin su fondo, y corta la orilla derecha de los recuadros. El PDF no lo necesita. */
    private static final String NAVEGADOR = "@media print { html { -webkit-print-color-adjust: exact; print-color-adjust: exact; } body { padding-right: 1px; } }\n";

    private InvoiceSheet() {}

    static String html(SaleDtos.Ticket t, InvoiceLook look, @Nullable BigDecimal recibido) {
        return html(t, look, recibido, NAVEGADOR + enPantalla(esMedia(look)));
    }

    static byte[] pdf(SaleDtos.Ticket t, InvoiceLook look) {
        return InvoicePdf.render(html(t, look, null, ""));
    }

    private static String html(SaleDtos.Ticket t, InvoiceLook look, @Nullable BigDecimal recibido, String soloNavegador) {
        InvoiceOptions o = look.style().options();
        boolean media = esMedia(look);
        // En media carta hay que ahorrar altura: lo que en carta va en varias líneas aquí va seguido.
        String corte = media ? " · " : "<br/>";
        String color = look.color();
        StringBuilder sb = new StringBuilder(8192);
        sb.append("<!DOCTYPE html>\n<html lang=\"es\"><head><meta charset=\"UTF-8\"/><title>").append(esc(InvoiceText.titulo(t)))
          .append("</title><style>").append(hoja(media, t)).append(soloNavegador).append(ESTILO).append(media ? ESTILO_MEDIA : "")
          .append(base(look.style().base(), color)).append("</style></head><body>");
        encabezado(sb, t, look, media);
        // La segunda hoja de una anulada, suelta, parecería vigente: el aviso va en cada una, y el título de una tabla se repite.
        boolean enSuLugar = InvoiceText.anulada(t) && !InvoiceStamp.suelta(t, o);
        if (enSuLugar) {
            sb.append("<table class=\"hojas\"><thead><tr><td>")
              .append(InvoiceStamp.conMarco(look.style()) ? "<div class=\"anulada\">" : "<div class=\"anulada\" style=\"border: 0; padding: 0\">").append("<b>ANULADA</b>");
            if (InvoiceText.conMotivo(t, o)) sb.append(corte).append("Motivo: ").append(esc(t.voidReason()));
            sb.append("</div></td></tr></thead><tbody><tr><td>");
        }
        cliente(sb, t, o, media);
        renglones(sb, t, o);
        // Juntos: si no caben pasan todos a la otra hoja, que con lo fiscal solo no diría ni cuánto es.
        sb.append("<div class=\"junto\">");
        cierre(sb, t, look, recibido);
        if (InvoiceText.conFirma(t, o)) sb.append("<div class=\"firma\">").append(esc(InvoiceText.firma(t))).append("</div>");
        sb.append("<div class=\"fel\">").append(String.join(corte, InvoiceText.fiscal(t))).append("</div></div>");
        if (enSuLugar) sb.append("</td></tr></tbody></table>");
        // Al final: lo último que se dibuja queda encima.
        if (InvoiceStamp.suelta(t, o)) {
            sb.append(InvoiceStamp.html(t, look.style(), 0, ANCHO - 2 * lado(media), alto(media) - arriba(media) - abajo(media)));
        }
        return sb.append("</body></html>").toString();
    }

    private static boolean esMedia(InvoiceLook look) { return InvoiceStyle.HALF_LETTER.equals(look.style().paper()); }

    // Milímetros: 8.5 pulgadas de ancho, y 11 o 5.5 de alto.
    private static final double ANCHO = 215.9;

    private static double alto(boolean media) { return media ? 139.7 : 279.4; }

    private static int arriba(boolean media) { return media ? 9 : 14; }

    private static int lado(boolean media) { return media ? 12 : 14; }

    private static int abajo(boolean media) { return media ? 12 : 16; }

    private static String margen(boolean media) { return arriba(media) + "mm " + lado(media) + "mm " + abajo(media) + "mm"; }

    private static String hoja(boolean media, SaleDtos.Ticket t) {
        return "@page { size: " + ANCHO + "mm " + alto(media) + "mm; margin: " + margen(media) + ";"
                // En todas, de qué documento es. Va en el estilo: solo lo que no puede cerrar el texto ni la etiqueta.
                + " @bottom-left { content: \"" + InvoiceText.titulo(t).replaceAll("[^\\p{L}\\p{N} ./_-]", "")
                + "\"; font-family: Helvetica, Arial, sans-serif; font-size: 9px; color: #666; }"
                + " @bottom-right { content: \"Página \" counter(page) \" de \" counter(pages);"
                + " font-family: Helvetica, Arial, sans-serif; font-size: 9px; color: #666; } }\n";
    }

    /** En pantalla no hay hojas: es una sola, con el ancho y el margen del papel. */
    private static String enPantalla(boolean media) {
        return "@media screen { body { position: relative; box-sizing: border-box; width: " + ANCHO + "mm; min-height: " + alto(media)
                + "mm; padding: " + margen(media) + "; } body .zona { position: absolute; margin: " + arriba(media) + "mm 0 0 " + lado(media) + "mm; } }\n";
    }

    /** Lo que distingue a cada base. */
    private static String base(String base, String color) {
        String tinta = InvoiceColor.enPapel(color);
        String encima = InvoiceColor.sobre(color);
        String titulos = ".negocio, .tipo, .total td { color: " + tinta + "; }\n";
        // El fondo va también en la fila: a escala, entre celda y celda se vería una raya blanca.
        String columnas = ".items thead tr, .items th { background: " + color + "; color: " + encima + "; }\n";
        String recuadro = ".cliente { border: 1px solid #ccc; }\n";
        return switch (base) {
            case InvoiceStyle.MODERN -> titulos
                    + ".tipo { font-size: 1.9em; font-weight: normal; }\n.raya { border-top: 1px solid " + tinta + "; }\n"
                    + ".cliente td { background: #f4f2f2; }\n.items th { border-bottom: 2px solid " + tinta + "; }\n";
            case InvoiceStyle.BAND -> ".total td { color: " + tinta + "; }\n" + columnas + recuadro
                    + ".cab { margin-bottom: 14px; background: " + color + "; }\n.cab td { background: " + color + "; color: " + encima + "; padding: 14px 16px; }\n"
                    + ".cab td.logo { padding-right: 0; }\n.logo div { background: #fff; padding: 6px; border-radius: 6px; }\n";
            default -> titulos + columnas + recuadro + ".raya { border-top: 3px solid " + tinta + "; }\n";
        };
    }

    private static void encabezado(StringBuilder sb, SaleDtos.Ticket t, InvoiceLook look, boolean media) {
        sb.append("<table class=\"cab\"><tr>");
        if (look.style().options().logo() && look.logo() != null) {
            sb.append("<td class=\"logo\"><div>").append(media ? look.logo().img(150, 48) : look.logo().img(180, 70)).append("</div></td>");
        }
        sb.append("<td><div class=\"negocio\">").append(esc(t.companyName())).append("</div>");
        List<String> datos = new ArrayList<>(InvoiceText.negocio(t).stream().map(InvoiceText::esc).toList());
        // Van seguidos y en media carta no siempre caben en una línea: que no se parta un número.
        String contacto = InvoiceText.contacto(t).stream().map(d -> "<span class=\"n\">" + esc(d) + "</span>").collect(Collectors.joining(" · "));
        if (!contacto.isEmpty()) datos.add(contacto);
        sb.append(String.join(media ? " · " : "<br/>", datos));
        sb.append("</td><td class=\"r n\"><div class=\"tipo\">").append(InvoiceText.nombreTipo(t.docType())).append("</div>");
        if (InvoiceText.conSerieYNumero(t)) {
            // Todo en negrita: con solo el número, el PDF le quita ancho a la columna y lo baja a otra línea.
            sb.append("<div><b>Serie ").append(esc(t.fel().series())).append("</b></div><div><b>No. ").append(esc(t.fel().number())).append("</b></div>");
        } else {
            sb.append("<div><b>").append(esc(t.docNumber())).append("</b></div>");
        }
        if (t.saleDate() != null && !fechaAbajo(t, media)) sb.append("<div>").append(InvoiceText.fecha(t.saleDate())).append("</div>");
        sb.append("</td></tr></table>");
        if (!look.style().is(InvoiceStyle.BAND)) sb.append("<div class=\"raya\"></div>");
    }

    /** Con serie y número el encabezado de media carta crece una línea, y una venta de tres productos ya no cabría en la hoja. */
    private static boolean fechaAbajo(SaleDtos.Ticket t, boolean media) { return media && InvoiceText.conSerieYNumero(t); }

    private static void cliente(StringBuilder sb, SaleDtos.Ticket t, InvoiceOptions o, boolean media) {
        sb.append("<table class=\"cliente\"><tr><td><div class=\"m\">Cliente</div><b>").append(esc(t.clientName()))
          .append("</b><div>NIT ").append(esc(t.clientNit())).append("</div></td><td class=\"r\">");
        if (t.saleDate() != null && fechaAbajo(t, media)) {
            sb.append("<div><span class=\"m\">Fecha</span> ").append(InvoiceText.fecha(t.saleDate())).append("</div>");
        }
        if (o.cashier() && noVacio(t.cashier())) sb.append("<div><span class=\"m\">Atendió</span> ").append(esc(t.cashier())).append("</div>");
        // Una nota tiene que decir qué factura cambia; sin eso no sirve de comprobante.
        if (noVacio(t.relatedDocNumber())) {
            sb.append("<div><span class=\"m\">Modifica</span> ").append(esc(t.relatedDocNumber())).append("</div>");
            if (noVacio(t.reason())) sb.append("<div><span class=\"m\">Motivo</span> ").append(esc(t.reason())).append("</div>");
        }
        sb.append("</td></tr></table>");
    }

    private static void renglones(StringBuilder sb, SaleDtos.Ticket t, InvoiceOptions o) {
        sb.append("<table class=\"items\"><thead><tr>");
        if (o.productCode()) sb.append("<th>CÓDIGO</th>");
        sb.append("<th>DESCRIPCIÓN</th><th class=\"r\">CANT.</th><th>UNIDAD</th><th class=\"r\">PRECIO</th>");
        if (o.discountColumn()) sb.append("<th class=\"r\">DESC.</th>");
        sb.append("<th class=\"r\">TOTAL</th></tr></thead><tbody>");
        for (SaleDtos.TicketLine l : t.lines()) {
            boolean descuento = InvoiceText.conDescuento(l);
            boolean anticipo = descuento && InvoiceText.esAnticipo(l);
            sb.append("<tr>");
            if (o.productCode()) sb.append("<td>").append(esc(l.code())).append("</td>");
            sb.append("<td>").append(esc(l.description()));
            // Sin su columna el descuento se dice aquí: si no, cantidad por precio no daría el total.
            if (anticipo || descuento && !o.discountColumn()) {
                sb.append("<div class=\"nota\">").append(anticipo ? "Anticipo aplicado" : "Descuento");
                if (!o.discountColumn()) sb.append(": ").append(quetzales(l.discount()));
                sb.append("</div>");
            }
            sb.append("</td><td class=\"r n\">").append(num(l.quantity())).append("</td><td>").append(esc(InvoiceText.unidad(l)))
              .append("</td><td class=\"r n\">").append(quetzales(l.unitPrice())).append("</td>");
            if (o.discountColumn()) sb.append("<td class=\"r n\">").append(descuento ? quetzales(l.discount()) : "—").append("</td>");
            sb.append("<td class=\"r n\">").append(quetzales(l.total())).append("</td></tr>");
        }
        sb.append("</tbody></table>");
    }

    private static void cierre(StringBuilder sb, SaleDtos.Ticket t, InvoiceLook look, @Nullable BigDecimal recibido) {
        sb.append("<table class=\"cierre\"><tr><td class=\"izq\">");
        if (look.style().options().payment()) tabla(sb, InvoiceText.pago(t, recibido));
        String vence = InvoiceText.vence(t);
        if (vence != null) sb.append("<div class=\"vence\">").append(vence).append("</div>");
        if (!InvoiceText.puntos(t).isEmpty()) {
            sb.append("<div class=\"bloque\">");
            tabla(sb, InvoiceText.puntos(t));
            sb.append("</div>");
        }
        String pie = InvoiceText.pie(t, look);
        if (pie != null) sb.append("<div class=\"bloque\">").append(pie).append("</div>");
        sb.append("</td><td class=\"suma\"><table>");
        for (Dato d : InvoiceText.sumas(t)) {
            sb.append("<tr><td class=\"m\">").append(esc(d.nombre())).append("</td><td class=\"r n\">").append(esc(d.valor())).append("</td></tr>");
        }
        sb.append("<tr class=\"total\"><td>TOTAL</td><td class=\"r n\">").append(quetzales(t.total())).append("</td></tr></table></td></tr></table>");
    }

    private static void tabla(StringBuilder sb, List<Dato> datos) {
        sb.append("<table>");
        for (Dato d : datos) {
            sb.append(d.detalle() ? "<tr class=\"detalle\">" : "<tr>").append("<td class=\"izq\">").append(esc(d.nombre()))
              .append("</td><td class=\"r n\">").append(esc(d.valor())).append("</td></tr>");
        }
        sb.append("</table>");
    }
}
