package com.erp_maya.invoice;

import com.erp_maya.pos.dto.SaleDtos;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.Locale;

import static com.erp_maya.invoice.InvoiceText.esc;

/**
 * «ANULADA» donde la puso el diseño ({@link InvoiceMark}), encima de lo demás.
 *
 * Quede donde quede, se ve entera: no baja de un tamaño legible, y si girada o en una orilla no
 * cabe, se encoge o se corre. Las medidas van en milímetros y ya calculadas: openhtmltopdf toma el
 * alto de {@code translate(-50%)} del ancho, y un aviso que se salga por abajo agrega una hoja.
 * No es transparente porque el PDF no lo admite.
 * En carta y media carta sale igual en cada hoja: es {@code fixed}, y al imprimir eso se repite.
 *
 * La consola lo mueve sobre la vista previa: lo encuentra por {@code .sello} y su {@code data-mark}, y en su lugar
 * por {@code .aviso} en el rollo y {@code .anulada} en las hojas.
 */
final class InvoiceStamp {

    static final String ROJO = "#b3261e";

    /** Con menos no se leería. */
    private static final double MIN_ANCHO = 28;
    private static final double MIN_MOTIVO = 2.4;

    // Lo que mide, en veces el alto de su letra. Siempre en Helvetica, para que el ancho no dependa de la base.
    private static final double ANCHO = 6.2;
    private static final double RENGLON = 1.2;
    private static final double AIRE = 0.15;
    private static final double MARCO = 0.09;
    private static final double MOTIVO = 0.3;
    private static final PDFont HELVETICA = new PDType1Font(Standard14Fonts.FontName.HELVETICA);

    private InvoiceStamp() {}

    /** La saca de su lugar el diseño; sin eso va en el suyo. */
    static boolean suelta(SaleDtos.Ticket t, InvoiceOptions o) { return InvoiceText.anulada(t) && o.voidMark() != null; }

    /** El marco es de las hojas; en un rollo, si el diseño lo pide. */
    static boolean conMarco(InvoiceStyle s) {
        Boolean marco = s.options().voidFrame();
        return marco == null ? !InvoiceStyle.ROLL_80.equals(s.paper()) : marco;
    }

    /** En un espacio de {@code ancho} por {@code alto} milímetros que empieza {@code izq} a la derecha. */
    static String html(SaleDtos.Ticket t, InvoiceStyle s, double izq, double ancho, double alto) {
        Medida m = medida(t, s, ancho, alto);
        InvoiceMark donde = s.options().voidMark();
        double x = dentro(donde.x() * ancho / 100, m.izquierda, m.derecha, ancho);
        double y = dentro(donde.y() * alto / 100, m.arriba, m.abajo, alto);
        return mm("<div class=\"zona\" style=\"top: 0; left: %smm; width: %smm; height: %smm; overflow: hidden\">", izq, ancho, alto)
                + sello(t, s, m, "top: 0; left: 0; transform: " + mm("translate(%smm, %smm)", x - m.ancho / 2, y - m.centro) + " rotate(" + donde.angle() + "deg)")
                + "</div>";
    }

    /** En un rollo que mide lo que la venta: solo el navegador, al dibujarlo, sabe cuánto es. */
    static String enRollo(SaleDtos.Ticket t, InvoiceStyle s, double ancho) {
        Medida m = medida(t, s, ancho, Double.MAX_VALUE);
        InvoiceMark donde = s.options().voidMark();
        double x = dentro(donde.x() * ancho / 100, m.izquierda, m.derecha, ancho);
        return "<div class=\"zona\">" + sello(t, s, m, mm("left: %smm; margin-top: -%smm; ", x - m.ancho / 2, m.centro)
                + "top: max(" + mm("%smm, min(", -m.arriba) + numero(donde.y()) + mm("%%, 100%% - %smm)); ", m.abajo)
                + "transform: rotate(" + donde.angle() + "deg)") + "</div>";
    }

    private static String sello(SaleDtos.Ticket t, InvoiceStyle s, Medida m, String lugar) {
        InvoiceMark d = s.options().voidMark();
        StringBuilder sb = new StringBuilder("<div class=\"sello\" data-mark=\"")
                .append(numero(d.x())).append(',').append(numero(d.y())).append(',').append(d.size()).append(',').append(d.angle())
                .append("\" style=\"position: absolute; box-sizing: border-box; ").append(mm("width: %smm; padding: %smm 0; ", m.ancho, AIRE * m.letra));
        if (conMarco(s)) sb.append(mm("border: %smm solid ", MARCO * m.letra)).append(ROJO).append("; ");
        sb.append("color: ").append(ROJO).append("; font-family: Helvetica, Arial, sans-serif; text-align: center; line-height: ").append(RENGLON)
          .append(mm("; transform-origin: %smm %smm; ", m.ancho / 2, m.centro)).append(lugar).append("\"><div style=\"")
          .append(mm("font-size: %smm; ", m.letra)).append("font-weight: bold; letter-spacing: 0.1em; white-space: nowrap\">ANULADA</div>");
        if (InvoiceText.conMotivo(t, s.options())) {
            sb.append("<div style=\"").append(mm("font-size: %smm; padding: 0 %smm; ", m.motivo, AIRE * m.letra)).append("word-wrap: break-word\">Motivo: ")
              .append(esc(t.voidReason())).append("</div>");
        }
        return sb.append("</div>").toString();
    }

    /** Cuánto mide, y hasta dónde llega ya girado desde el centro de la palabra. */
    private record Medida(double letra, double motivo, double ancho, double centro,
                          double izquierda, double derecha, double arriba, double abajo) {}

    private static Medida medida(SaleDtos.Ticket t, InvoiceStyle s, double ancho, double alto) {
        double minima = MIN_ANCHO / ANCHO;
        double letra = Math.max(minima, s.options().voidMark().size() * ancho / 100 / ANCHO);
        Medida m = medida(t, s, letra);
        while (letra > minima && (m.derecha - m.izquierda > ancho || m.abajo - m.arriba > alto)) {
            letra = Math.max(minima, letra * 0.99);
            m = medida(t, s, letra);
        }
        return m;
    }

    private static Medida medida(SaleDtos.Ticket t, InvoiceStyle s, double letra) {
        double ancho = ANCHO * letra;
        double borde = (AIRE + (conMarco(s) ? MARCO : 0)) * letra;
        double centro = borde + RENGLON / 2 * letra;
        double motivo = Math.max(MIN_MOTIVO, MOTIVO * letra);
        double abajo = RENGLON / 2 * letra + borde;
        if (InvoiceText.conMotivo(t, s.options())) {
            double cabe = (ancho - 2 * (AIRE + (conMarco(s) ? MARCO : 0)) * letra) / motivo;
            abajo += renglones("Motivo: " + t.voidReason(), cabe) * RENGLON * motivo;
        }
        double giro = Math.toRadians(s.options().voidMark().angle());
        double izquierda = 0, derecha = 0, arriba = 0, fondo = 0;
        for (double x : new double[]{-ancho / 2, ancho / 2}) {
            for (double y : new double[]{-centro, abajo}) {
                double gx = x * Math.cos(giro) - y * Math.sin(giro);
                double gy = x * Math.sin(giro) + y * Math.cos(giro);
                izquierda = Math.min(izquierda, gx);
                derecha = Math.max(derecha, gx);
                arriba = Math.min(arriba, gy);
                fondo = Math.max(fondo, gy);
            }
        }
        return new Medida(letra, motivo, ancho, centro, izquierda, derecha, arriba, fondo);
    }

    /** En cuántos renglones se parte un texto, palabra por palabra. {@code cabe}: el ancho, en veces el alto de su letra. */
    private static int renglones(String texto, double cabe) {
        int n = 1;
        double va = 0;
        for (String palabra : texto.strip().split("\\s+")) {
            double mide = mide(palabra);
            if (va > 0 && va + mide(" ") + mide > cabe) {
                n++;
                va = 0;
            }
            va += (va > 0 ? mide(" ") : 0) + mide;
            // Una palabra más larga que el renglón se corta donde llegue.
            while (va > cabe) {
                n++;
                va -= cabe;
            }
        }
        return n;
    }

    private static double mide(String texto) {
        try {
            return HELVETICA.getStringWidth(texto) / 1000;
        } catch (IOException | IllegalArgumentException e) {
            // Con un signo que la letra no tiene.
            return texto.length() * 0.6;
        }
    }

    /** Corrido lo justo para que quepa. */
    private static double dentro(double centro, double desde, double hasta, double espacio) {
        return Math.max(-desde, Math.min(centro, espacio - hasta));
    }

    private static String mm(String texto, Object... medidas) {
        Object[] m = new Object[medidas.length];
        for (int i = 0; i < m.length; i++) m[i] = String.format(Locale.ROOT, "%.3f", (Double) medidas[i]);
        return String.format(Locale.ROOT, texto, m);
    }

    private static String numero(double v) { return BigDecimal.valueOf(v).stripTrailingZeros().toPlainString(); }
}
