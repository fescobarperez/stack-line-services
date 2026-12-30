package com.erp_maya.invoice;

import com.erp_maya.fel.service.FelSettingsService;
import com.erp_maya.fel.service.FelStatus;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.SaleService;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Lo que dice una factura, sea cual sea su diseño: qué datos lleva y con qué palabras. Cada
 * dibujo solo decide dónde van.
 */
public final class InvoiceText {

    private static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String EFECTIVO = "efectivo";
    /** Origen del descuento de un renglón pagado con saldo a favor (sale_items.discount_source). */
    private static final String ANTICIPO = "anticipo";

    private InvoiceText() {}

    /** Un renglón de dos columnas; `detalle` si explica al de arriba. */
    record Dato(String nombre, String valor, boolean detalle) {
        Dato(String nombre, String valor) { this(nombre, valor, false); }
    }

    // ── Qué lleva ─────────────────────────────────────────────────────────

    /** Bajo el nombre del negocio: razón social, sucursal, dirección, NIT y teléfono. */
    static List<String> emisor(SaleDtos.Ticket t) {
        List<String> datos = new ArrayList<>(negocio(t));
        if (!contacto(t).isEmpty()) datos.add(String.join(" · ", contacto(t)));
        return datos;
    }

    static List<String> negocio(SaleDtos.Ticket t) {
        return Stream.of(t.legalName(), t.branchName(), t.companyAddress()).filter(InvoiceText::noVacio).toList();
    }

    static List<String> contacto(SaleDtos.Ticket t) {
        List<String> contacto = new ArrayList<>();
        if (noVacio(t.companyNit())) contacto.add("NIT " + t.companyNit());
        if (noVacio(t.companyPhone())) contacto.add("Tel " + t.companyPhone());
        return contacto;
    }

    /** Los importes de arriba del total. */
    static List<Dato> sumas(SaleDtos.Ticket t) {
        List<Dato> d = new ArrayList<>();
        d.add(new Dato("Subtotal", quetzales(t.subtotal())));
        // `discountTotal` ya trae lo canjeado: va en su propia línea.
        BigDecimal canje = t.loyalty() == null || esNota(t) ? BigDecimal.ZERO : cero(t.loyalty().discount());
        BigDecimal rebaja = cero(t.discountTotal()).subtract(canje);
        if (rebaja.signum() > 0) d.add(new Dato("Descuento", "-" + quetzales(rebaja)));
        if (canje.signum() > 0) d.add(new Dato("Canje de " + t.loyalty().redeemed() + " puntos", "-" + quetzales(canje)));
        d.add(new Dato("Gravable", quetzales(t.taxableBase())));
        d.add(new Dato("IVA " + num(t.taxRate()) + "%", quetzales(t.tax())));
        return d;
    }

    /** Cómo se pagó, con el cambio si la caja dice cuánto recibió. */
    static List<Dato> pago(SaleDtos.Ticket t, @Nullable BigDecimal recibido) {
        String medio = t.credit() ? (esNota(t) ? "SU CUENTA" : "CRÉDITO")
                : noVacio(t.paymentMethod()) ? t.paymentMethod().toUpperCase(Locale.ROOT) : "—";
        String pago = (esNota(t) ? "Devuelto en: " : "Pago: ") + medio;
        BigDecimal enEfectivo = enEfectivo(t);
        boolean conCambio = recibido != null && enEfectivo.signum() > 0 && recibido.compareTo(enEfectivo) >= 0;
        List<SaleDtos.TicketPayment> formas = desglose(t);
        List<Dato> d = new ArrayList<>();
        d.add(new Dato(pago, quetzales(conCambio && formas.isEmpty() ? recibido : t.total())));
        // Pago dividido: cada forma con su monto y su autorización o referencia.
        for (SaleDtos.TicketPayment p : formas) {
            d.add(new Dato(etiquetaPago(p.method()) + (noVacio(p.reference()) ? " · Ref. " + p.reference() : ""), quetzales(p.amount()), true));
        }
        if (conCambio) {
            if (!formas.isEmpty()) d.add(new Dato("Efectivo recibido", quetzales(recibido)));
            d.add(new Dato("Cambio", quetzales(recibido.subtract(enEfectivo))));
        }
        return d;
    }

    /** Cuándo vence la venta al crédito, o nulo. Va aunque el diseño no lleve la forma de pago. */
    static @Nullable String vence(SaleDtos.Ticket t) {
        return t.onCredit() == null || t.onCredit().dueDate() == null ? null : "Al crédito, vence el " + DIA.format(t.onCredit().dueDate());
    }

    static List<Dato> puntos(SaleDtos.Ticket t) {
        List<Dato> d = new ArrayList<>();
        if (t.loyalty() == null || esNota(t)) return d;
        if (t.loyalty().earned() > 0) d.add(new Dato("Puntos ganados", String.valueOf(t.loyalty().earned())));
        d.add(new Dato("Puntos disponibles", String.valueOf(t.loyalty().balance())));
        return d;
    }

    /** La firma de lo que se llevó fiado, o la que pide el diseño. Una anulada ya no se cobra. */
    static boolean conFirma(SaleDtos.Ticket t, InvoiceOptions o) {
        return !anulada(t) && (o.signature() || t.onCredit() != null && t.onCredit().signature());
    }

    /** Por qué se anuló. El aviso de anulada no depende de esto. */
    static boolean conMotivo(SaleDtos.Ticket t, InvoiceOptions o) { return !o.hideVoidReason() && noVacio(t.voidReason()); }

    static String firma(SaleDtos.Ticket t) { return "Recibí conforme: " + texto(t.clientName()); }

    /** Una nota no agradece la compra. El texto lo escribe la empresa: sale tal cual, con sus saltos de línea. */
    static @Nullable String pie(SaleDtos.Ticket t, InvoiceLook look) {
        if (esNota(t)) return null;
        return noVacio(look.footer()) ? esc(look.footer().strip()).replace("\r", "").replace("\n", "<br/>") : "¡GRACIAS POR SU COMPRA!";
    }

    /** Lo que exige la factura electrónica, línea por línea y ya en HTML. Ningún diseño lo puede quitar. */
    static List<String> fiscal(SaleDtos.Ticket t) {
        SaleDtos.TicketFel f = t.fel();
        if (f == null) return List.of("Documento sin certificación FEL");
        List<String> l = new ArrayList<>();
        if (FelSettingsService.PRUEBAS.equals(f.mode())) l.add("<b>DOCUMENTO DE PRUEBA, SIN VALIDEZ FISCAL</b>");
        l.add("DTE-FEL " + esc(f.dteType()) + (noVacio(f.series()) ? " · Serie " + esc(f.series()) : "")
                + (noVacio(f.number()) ? " · No. " + esc(f.number()) : ""));
        if (noVacio(f.authorization())) l.add("Autorización SAT: " + esc(f.authorization()));
        if (FelStatus.PENDIENTE.equals(f.status()) || FelStatus.RECHAZADO.equals(f.status())) {
            l.add("<b>Factura en proceso de certificación.</b>");
            l.add("Pida su factura con el número " + esc(numero(t)) + ".");
        }
        if (noVacio(f.resolution())) l.add("Resol. SAT " + esc(f.resolution()));
        if (noVacio(f.phrases())) l.add(esc(f.phrases()));
        if (noVacio(f.certifierName())) {
            l.add("Certificador: " + esc(f.certifierName()) + " · NIT " + esc(f.certifierNit()));
            if (f.certifiedAt() != null) l.add("Certificada: " + fecha(f.certifiedAt()));
        }
        return l;
    }

    // ── Reglas ────────────────────────────────────────────────────────────

    static boolean esNota(SaleDtos.Ticket t) { return SaleService.resta(t.docType()); }

    static boolean anulada(SaleDtos.Ticket t) { return "cancelled".equalsIgnoreCase(t.status()); }

    static String unidad(SaleDtos.TicketLine l) { return noVacio(l.unit()) ? l.unit() : "u"; }

    static boolean conDescuento(SaleDtos.TicketLine l) { return l.discount() != null && l.discount().signum() > 0; }

    /** El saldo a favor aplicado no es una rebaja: el anticipo ya se facturó al recibirlo. */
    static boolean esAnticipo(SaleDtos.TicketLine l) { return ANTICIPO.equalsIgnoreCase(l.discountSource()); }

    /**
     * Las formas de pago que se detallan: todas si son varias; una sola solo
     * si lleva autorización o referencia (si no, «Pago» ya lo dice todo).
     */
    static List<SaleDtos.TicketPayment> desglose(SaleDtos.Ticket t) {
        List<SaleDtos.TicketPayment> pagos = t.payments() == null ? List.of() : t.payments();
        if (t.credit() || pagos.isEmpty()) return List.of();
        if (pagos.size() == 1 && !noVacio(pagos.get(0).reference())) return List.of();
        return pagos;
    }

    /** Lo que se cobró en efectivo: contra eso van lo recibido y el cambio. */
    static BigDecimal enEfectivo(SaleDtos.Ticket t) {
        if (t.credit()) return BigDecimal.ZERO;
        if (t.payments() == null || t.payments().isEmpty()) {
            return EFECTIVO.equalsIgnoreCase(t.paymentMethod()) ? cero(t.total()) : BigDecimal.ZERO;
        }
        return t.payments().stream().filter(p -> EFECTIVO.equalsIgnoreCase(p.method()))
                .map(p -> cero(p.amount())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** «tarjeta» → «Tarjeta»: el código guardado, legible en el papel. */
    static String etiquetaPago(String metodo) {
        if (!noVacio(metodo)) return "—";
        String m = metodo.trim().replace('_', ' ');
        return m.substring(0, 1).toUpperCase(Locale.ROOT) + m.substring(1).toLowerCase(Locale.ROOT);
    }

    public static String nombreTipo(String docType) {
        if (!noVacio(docType)) return "VENTA";
        return switch (docType.toUpperCase(Locale.ROOT)) {
            case "FACT", "FCAM" -> "FACTURA";
            case "NCRE" -> "NOTA DE CRÉDITO";
            case "NDEB" -> "NOTA DE DÉBITO";
            case "RECI" -> "RECIBO";
            default -> docType.toUpperCase(Locale.ROOT);
        };
    }

    /** ¿Se identifica con la serie y el número de la SAT? Los de una simulada son inventados. */
    static boolean conSerieYNumero(SaleDtos.Ticket t) {
        SaleDtos.TicketFel f = t.fel();
        return f != null && !FelSettingsService.SIMULADO.equals(f.mode()) && noVacio(f.series()) && noVacio(f.number());
    }

    /** Con qué número la pide el cliente: el de la SAT, o el correlativo mientras no lo tenga. */
    public static @Nullable String numero(SaleDtos.Ticket t) {
        return conSerieYNumero(t) ? t.fel().series() + "-" + t.fel().number() : t.docNumber();
    }

    /** «FACTURA 17629DA1-798639410»: también es el nombre que propone el navegador al guardar la impresión. */
    static String titulo(SaleDtos.Ticket t) {
        return noVacio(numero(t)) ? nombreTipo(t.docType()) + " " + numero(t) : nombreTipo(t.docType());
    }

    // ── Apoyo ─────────────────────────────────────────────────────────────

    static String fecha(Instant cuando) { return FECHA.format(cuando.atZone(GUATEMALA)); }

    public static String quetzales(BigDecimal v) {
        DecimalFormat f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return "Q " + f.format(cero(v).setScale(2, RoundingMode.HALF_UP));
    }

    static String num(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static BigDecimal cero(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    private static String texto(String v) { return v == null ? "" : v; }

    static boolean noVacio(String s) { return s != null && !s.isBlank(); }

    public static String esc(String v) {
        if (v == null) return "";
        return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
