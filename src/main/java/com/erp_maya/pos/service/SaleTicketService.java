package com.erp_maya.pos.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.domain.Establishment;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.company.service.CompanyNames;
import com.erp_maya.fel.domain.FelDocument;
import com.erp_maya.fel.repository.FelDocumentRepository;
import com.erp_maya.fel.service.FelSettingsService;
import com.erp_maya.fel.service.FelStatus;
import com.erp_maya.loyalty.repository.LoyaltyAccountRepository;
import com.erp_maya.mail.service.MailService;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * El ticket de una venta del POS: lo que se imprime, se descarga en PDF o se
 * manda por correo al terminar la venta.
 *
 * Se arma aquí, con los datos guardados, y no en la pantalla: el ticket de la
 * pantalla traía la empresa, el NIT, el cajero y la autorización SAT escritos
 * a mano, y un comprobante con datos fiscales inventados no se le entrega a
 * un cliente. Empresa y NIT salen de la configuración (las mismas claves que
 * el PDF de la cotización), la sucursal y el cajero de la venta, el DTE de su
 * certificación.
 */
@Singleton
public class SaleTicketService {

    private static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Origen del descuento de un renglón pagado con saldo a favor (sale_items.discount_source). */
    private static final String ANTICIPO = "anticipo";

    private final SaleRepository sales;
    private final FelDocumentRepository felDocuments;
    private final CompanyRepository companies;
    private final CompanySettingRepository settings;
    private final MailService mail;
    private final LoyaltyAccountRepository loyalty;
    private final TenantContext tenant;

    public SaleTicketService(SaleRepository sales, FelDocumentRepository felDocuments,
                             CompanyRepository companies, CompanySettingRepository settings,
                             MailService mail, LoyaltyAccountRepository loyalty, TenantContext tenant) {
        this.loyalty = loyalty;
        this.sales = sales;
        this.felDocuments = felDocuments;
        this.companies = companies;
        this.settings = settings;
        this.mail = mail;
        this.tenant = tenant;
    }

    @Transactional
    public SaleDtos.Ticket ticket(Long saleId) {
        Long companyId = tenant.getCompanyId();
        Sale s = sales.findByIdAndCompanyId(saleId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Venta " + saleId + " no encontrada"));
        Company c = companies.findById(companyId).orElse(null);
        Branch b = s.getBranch();
        Establishment est = b != null ? b.getEstablishment() : null;

        // El nombre del ticket es el comercial del establecimiento; la razón
        // social va debajo solo si es distinta.
        String razon = CompanyNames.legal(k -> ajuste(companyId, k), c);
        String comercial = est != null && noVacio(est.getCommercialName()) ? est.getCommercialName().trim()
                : CompanyNames.trade(k -> ajuste(companyId, k), c);
        String nitTabla = c != null && c.getNit() != null ? c.getNit() : "";
        String direccion = primero(b != null ? b.getAddress() : null,
                est != null ? est.getAddress() : null, ajuste(companyId, "company.address"));
        String telefono = primero(est != null ? est.getPhone() : null, ajuste(companyId, "company.phone"));

        // El subtotal del ticket es la suma de las líneas tal como se cobraron
        // (IVA incluido). sales.subtotal guarda la base sin IVA y, impreso
        // arriba del total, se leería como si faltara dinero.
        BigDecimal sumaLineas = BigDecimal.ZERO;
        List<SaleDtos.TicketLine> lineas = new ArrayList<>();
        for (SaleItem i : s.getItems()) {
            sumaLineas = sumaLineas.add(cero(i.getLineTotal()));
            String nombre = i.getProduct() != null ? i.getProduct().getName()
                    : (noVacio(i.getConcept()) ? i.getConcept() : "Servicio");
            lineas.add(new SaleDtos.TicketLine(nombre, i.getQuantity(), i.unitLabel(), i.getUnitPrice(),
                    i.getDiscount(), i.getLineTotal(), i.getDiscountSource()));
        }

        BigDecimal total = cero(s.getTotal());
        BigDecimal iva = cero(s.getTax());
        FelDocument dte = felDocuments.findBySaleIdAndCompanyIdOrderByIdDesc(s.getId(), companyId).stream()
                .filter(f -> !FelStatus.DESCARTADO.equals(f.getStatus()) && (f.getCertifiedAt() != null
                        || noVacio(f.getAuthorizationNumber()) || FelStatus.PENDIENTE.equals(f.getStatus())
                        || FelStatus.RECHAZADO.equals(f.getStatus())))
                .findFirst().orElse(null);
        SaleDtos.TicketFel fel = dte == null ? null : fel(dte, ajuste(companyId, "fel.resolution"));
        // Lo que va impreso es lo que se certificó: quién emite y a nombre de quién, aunque la ficha haya cambiado.
        boolean deLaSat = dte != null && !FelSettingsService.SIMULADO.equals(dte.getMode());

        return new SaleDtos.Ticket(s.getId(), s.getDocType(), s.getDocNumber(), s.getSaleDate(),
                comercial, comercial.equals(razon) && !(deLaSat && noVacio(dte.getIssuerName())) ? null
                        : deLaSat && noVacio(dte.getIssuerName()) ? dte.getIssuerName() : razon,
                primero(deLaSat ? dte.getIssuerNit() : null, ajuste(companyId, "company.nit"), nitTabla),
                direccion, telefono,
                b != null ? b.getName() : null,
                cajero(s),
                deLaSat && noVacio(dte.getReceptorName()) ? dte.getReceptorName()
                        : s.getClient() != null ? s.getClient().getName() : "Consumidor final",
                deLaSat && noVacio(dte.getReceptorNit()) ? dte.getReceptorNit()
                        : s.getClient() != null && noVacio(s.getClient().getNit()) ? s.getClient().getNit() : "CF",
                s.getClient() != null ? s.getClient().getEmail() : null,
                lineas, sumaLineas, cero(s.getDiscountTotal()), total.subtract(iva), iva,
                s.getTaxRate(), total, s.getPaymentMethod(), s.isCredit(), fel,
                s.getStatus(), s.getVoidedAt(), s.getVoidReason(),
                s.getPayments().stream()
                        .map(p -> new SaleDtos.TicketPayment(p.getMethod(), p.getAmount(), p.getReference()))
                        .toList(),
                s.getRelatedSaleId() == null ? null : sales.findByIdAndCompanyId(s.getRelatedSaleId(), companyId)
                        .map(Sale::getDocNumber).orElse(null),
                s.getReason(), puntos(s),
                s.isCredit() && !SaleService.resta(s) ? new SaleDtos.TicketCredit(s.getDueDate(), s.getCashRegister() != null) : null);
    }

    /** Quién cobró. Las ventas de antes no lo guardaban, pero la caja solo vende en el turno propio: es el del turno. */
    private static @Nullable String cajero(Sale s) {
        if (s.getUser() != null) return s.getUser().getName();
        return s.getCashRegister() != null && s.getCashRegister().getUser() != null ? s.getCashRegister().getUser().getName() : null;
    }

    /** Los puntos de la venta. En una nota de crédito no van: ahí son los que se deshicieron. */
    private @Nullable SaleDtos.TicketLoyalty puntos(Sale s) {
        if (s.getLoyaltyAccountId() == null || SaleService.resta(s)) return null;
        return loyalty.findByIdAndCompanyId(s.getLoyaltyAccountId(), s.getCompanyId())
                .map(a -> new SaleDtos.TicketLoyalty(s.getLoyaltyPointsEarned(), s.getLoyaltyPointsRedeemed(),
                        cero(s.getLoyaltyDiscount()), a.getPointsBalance()))
                .orElse(null);
    }

    /**
     * El ticket en PDF, del ancho de un rollo de 80 mm.
     *
     * Recibe el ticket ya armado y no el id: {@link #ticket} es la única parte
     * que necesita transacción, y llamarla desde aquí no pasaría por el proxy
     * de Micronaut (las líneas de la venta reventarían al leerse).
     */
    public byte[] pdf(SaleDtos.Ticket t) {
        try (ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            PdfRendererBuilder b = new PdfRendererBuilder();
            b.useFastMode();
            b.withHtmlContent(xhtml(t), null);
            b.toStream(salida);
            b.run();
            return salida.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("No se pudo generar el PDF del ticket: " + e.getMessage(), e);
        }
    }

    /** Manda el ticket en PDF al correo indicado, con el SMTP de la empresa. */
    public MailService.Resultado enviar(SaleDtos.Ticket t, String para) {
        byte[] adjunto = pdf(t);
        String doc = nombreDocumento(t);
        String asunto = doc + " · " + t.companyName();
        boolean nota = SaleService.resta(t.docType());
        String cuerpo = "<p>Hola" + (noVacio(t.clientName()) && !"Consumidor final".equals(t.clientName())
                ? " " + esc(t.clientName()) : "") + ",</p>"
                + "<p>Adjuntamos " + (nota ? "la" : "el comprobante de su compra") + " <b>" + esc(doc) + "</b> por <b>"
                + esc(quetzales(t.total())) + "</b>.</p>"
                + "<p>" + (nota ? "" : "¡Gracias por su compra!<br>") + esc(t.companyName()) + "</p>";
        return mail.enviar(para.trim(), asunto, cuerpo, adjunto, archivo(t));
    }

    /** Nombre del archivo PDF: el número del documento, sin caracteres raros. */
    public static String archivo(SaleDtos.Ticket t) {
        String base = noVacio(t.docNumber()) ? t.docNumber() : "venta-" + t.saleId();
        return "Ticket-" + base.replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
    }

    // ── Documento ─────────────────────────────────────────────────────────

    /**
     * El ticket en XHTML para openhtmltopdf. Monoespaciada como un rollo
     * térmico; el alto de la página sale de cuántos renglones hay, para que no
     * quede un metro de papel en blanco.
     */
    public static String xhtml(SaleDtos.Ticket t) {
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?><html><head><meta charset=\"UTF-8\"/><style>")
          .append("@page { size: 80mm ").append(altoMm(t)).append("mm; margin: 4mm 4mm; }")
          .append("body { font-family: monospace; font-size: 8.5pt; color: #111; margin: 0; }")
          .append(".c { text-align: center; } .b { font-weight: bold; } .s { font-size: 7.5pt; color: #444; }")
          .append(".h { font-size: 11pt; font-weight: bold; } .sep { border-top: 1px dashed #777; margin: 5px 0; }")
          .append("table { width: 100%; border-collapse: collapse; } td { padding: 1px 0; vertical-align: top; }")
          .append("td.r { text-align: right; white-space: nowrap; } td.n { white-space: nowrap; padding-right: 6px; }")
          // Los datos (cliente, motivo) parten de línea: sin eso, un nombre largo
          // ensanchaba la tabla y el papel cortaba el número, la fecha y el NIT.
          .append("td.d { text-align: right; word-wrap: break-word; } .tot td { font-weight: bold; font-size: 10.5pt; }")
          // Espacio para firmar arriba de la línea.
          .append(".firma { border-top: 1px solid #111; margin: 42px 8px 6px; padding-top: 3px; }")
          .append("</style></head><body>");

        sb.append("<div class=\"c\"><div class=\"h\">").append(esc(t.companyName())).append("</div>");
        if (noVacio(t.legalName())) sb.append("<div>").append(esc(t.legalName())).append("</div>");
        if (noVacio(t.branchName())) sb.append("<div>").append(esc(t.branchName())).append("</div>");
        if (noVacio(t.companyAddress())) sb.append("<div>").append(esc(t.companyAddress())).append("</div>");
        List<String> contacto = new ArrayList<>();
        if (noVacio(t.companyNit())) contacto.add("NIT " + t.companyNit());
        if (noVacio(t.companyPhone())) contacto.add("Tel " + t.companyPhone());
        if (!contacto.isEmpty()) sb.append("<div>").append(esc(String.join(" · ", contacto))).append("</div>");
        sb.append("</div><div class=\"sep\"></div>");
        // Una venta anulada se sigue pudiendo imprimir (auditoría), pero que no
        // se confunda con un comprobante vigente.
        if ("cancelled".equalsIgnoreCase(t.status())) {
            sb.append("<div class=\"c h\">*** ANULADA ***</div>");
            if (noVacio(t.voidReason())) sb.append("<div class=\"c s\">Motivo: ").append(esc(t.voidReason())).append("</div>");
            sb.append("<div class=\"sep\"></div>");
        }
        sb.append("<table>");

        fila(sb, nombreTipo(t.docType()), t.docNumber());
        fila(sb, "Fecha", t.saleDate() != null ? FECHA.format(t.saleDate().atZone(GUATEMALA)) : "");
        if (noVacio(t.cashier())) fila(sb, "Cajero", t.cashier());
        fila(sb, "Cliente", t.clientName());
        fila(sb, "NIT", t.clientNit());
        // Una nota tiene que decir qué factura cambia; sin eso no sirve de comprobante.
        if (noVacio(t.relatedDocNumber())) {
            fila(sb, "Modifica", t.relatedDocNumber());
            if (noVacio(t.reason())) fila(sb, "Motivo", t.reason());
        }
        sb.append("</table><div class=\"sep\"></div><table>");
        sb.append("<tr class=\"b\"><td>DESCRIPCIÓN</td><td class=\"r\">TOTAL</td></tr>");
        for (SaleDtos.TicketLine l : t.lines()) {
            sb.append("<tr><td>").append(esc(l.description())).append("</td><td class=\"r\">")
              .append(esc(quetzales(l.total()))).append("</td></tr>");
            sb.append("<tr><td class=\"s\" colspan=\"2\">").append(esc(num(l.quantity())))
              .append(' ').append(esc(noVacio(l.unit()) ? l.unit() : "u")).append(" x ")
              .append(esc(quetzales(l.unitPrice())));
            if (l.discount() != null && l.discount().signum() > 0) {
                // El saldo a favor aplicado no es una rebaja: el anticipo ya se facturó al recibirlo.
                sb.append(ANTICIPO.equalsIgnoreCase(l.discountSource()) ? " · anticipo " : " · desc. ")
                  .append(esc(quetzales(l.discount())));
            }
            sb.append("</td></tr>");
        }
        sb.append("</table><div class=\"sep\"></div><table>");
        fila(sb, "Subtotal", quetzales(t.subtotal()));
        BigDecimal canje = t.loyalty() == null ? BigDecimal.ZERO : cero(t.loyalty().discount());
        BigDecimal rebaja = cero(t.discountTotal()).subtract(canje);
        if (rebaja.signum() > 0) fila(sb, "Descuento", "-" + quetzales(rebaja));
        if (canje.signum() > 0) fila(sb, "Canje de " + t.loyalty().redeemed() + " puntos", "-" + quetzales(canje));
        fila(sb, "Gravable", quetzales(t.taxableBase()));
        fila(sb, "IVA " + num(t.taxRate()) + "%", quetzales(t.tax()));
        sb.append("</table><div class=\"sep\"></div><table><tr class=\"tot\"><td>TOTAL</td><td class=\"r\">")
          .append(esc(quetzales(t.total()))).append("</td></tr></table>");
        sb.append("<div class=\"sep\"></div><table>");
        boolean nota = SaleService.resta(t.docType());
        fila(sb, nota ? "Devuelto en" : "Pago", t.credit() ? (nota ? "SU CUENTA" : "CRÉDITO") : (noVacio(t.paymentMethod()) ? t.paymentMethod().toUpperCase(Locale.ROOT) : "—"));
        // Pago dividido: cada forma con su monto y su autorización o referencia.
        for (SaleDtos.TicketPayment p : desglose(t)) {
            sb.append("<tr><td class=\"s\">&#160;&#160;").append(esc(etiquetaPago(p.method())));
            if (noVacio(p.reference())) sb.append(" · Ref. ").append(esc(p.reference()));
            sb.append("</td><td class=\"r s\">").append(esc(quetzales(p.amount()))).append("</td></tr>");
        }
        if (t.onCredit() != null && t.onCredit().dueDate() != null) {
            sb.append("<tr><td class=\"b\" colspan=\"2\">Al crédito, vence el ").append(DIA.format(t.onCredit().dueDate())).append("</td></tr>");
        }
        if (t.loyalty() != null) {
            fila(sb, "Puntos ganados", String.valueOf(t.loyalty().earned()));
            fila(sb, "Puntos disponibles", String.valueOf(t.loyalty().balance()));
        }
        sb.append("</table>");
        if (firma(t)) {
            sb.append("<div class=\"firma c s\">Recibí conforme: ").append(esc(t.clientName())).append("</div>");
        }
        sb.append("<div class=\"sep\"></div>");

        sb.append("<div class=\"c s\">");
        if (t.fel() != null) {
            SaleDtos.TicketFel f = t.fel();
            if (FelSettingsService.PRUEBAS.equals(f.mode())) sb.append("<b>DOCUMENTO DE PRUEBA, SIN VALIDEZ FISCAL</b><br/>");
            sb.append("DTE-FEL ").append(esc(nn(f.dteType())));
            if (noVacio(f.series())) sb.append(" · Serie ").append(esc(f.series()));
            if (noVacio(f.number())) sb.append(" · No. ").append(esc(f.number()));
            if (noVacio(f.authorization())) sb.append("<br/>Autorización SAT: ").append(esc(f.authorization()));
            if (FelStatus.PENDIENTE.equals(f.status()) || FelStatus.RECHAZADO.equals(f.status())) {
                sb.append("<br/><b>Factura en proceso de certificación.</b><br/>Pida su factura con el número ")
                  .append(esc(nn(t.docNumber()))).append(".");
            }
            if (noVacio(f.resolution())) sb.append("<br/>Resol. SAT ").append(esc(f.resolution()));
            if (noVacio(f.phrases())) sb.append("<br/>").append(esc(f.phrases()));
            if (noVacio(f.certifierName())) {
                sb.append("<br/>Certificador: ").append(esc(f.certifierName())).append(" · NIT ").append(esc(nn(f.certifierNit())))
                  .append("<br/>Certificada: ").append(esc(FECHA.format(f.certifiedAt().atZone(GUATEMALA))));
            }
        } else {
            sb.append("Documento sin certificación FEL");
        }
        sb.append("</div>");
        if (!nota) sb.append("<div class=\"sep\"></div><div class=\"c\">¡GRACIAS POR SU COMPRA!</div>");
        sb.append("</body></html>");
        return sb.toString();
    }

    /** Alto del rollo en mm: cabecera, pie y dos renglones por línea vendida. */
    static int altoMm(SaleDtos.Ticket t) {
        int lineas = t.lines() == null ? 0 : t.lines().size();
        return Math.min(2000, 150 + lineas * 9 + desglose(t).size() * 5 + altoFel(t.fel())
                + (t.loyalty() != null ? 15 : 0)
                + (t.onCredit() != null ? 5 : 0) + (firma(t) ? 20 : 0)
                + (noVacio(t.clientName()) ? t.clientName().length() / 24 * 4 : 0)
                + (noVacio(t.relatedDocNumber()) ? 5 + (noVacio(t.reason()) ? 5 + t.reason().length() / 8 : 0) : 0));
    }

    /** Una factura certificada lleva la autorización completa, las frases y quién la certificó. */
    private static int altoFel(@Nullable SaleDtos.TicketFel f) {
        return f == null ? 0 : FelSettingsService.SIMULADO.equals(f.mode()) ? 10 : 35;
    }

    /** La firma del cliente en lo que se llevó fiado. Una anulada ya no se cobra. */
    private static boolean firma(SaleDtos.Ticket t) {
        return t.onCredit() != null && t.onCredit().signature() && !"cancelled".equalsIgnoreCase(t.status());
    }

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

    /** «tarjeta» → «Tarjeta»: el código guardado, legible en el papel. */
    static String etiquetaPago(String metodo) {
        if (!noVacio(metodo)) return "—";
        String m = metodo.trim().replace('_', ' ');
        return m.substring(0, 1).toUpperCase(Locale.ROOT) + m.substring(1).toLowerCase(Locale.ROOT);
    }

    // ── Apoyo ─────────────────────────────────────────────────────────────

    /** La resolución de Configuración solo acompaña a lo simulado: una factura certificada lleva la autorización de la SAT. */
    private static SaleDtos.TicketFel fel(FelDocument f, String resolucion) {
        return new SaleDtos.TicketFel(f.getDteType(), f.getSeries(), f.getNumber(),
                f.getAuthorizationNumber(), f.getCertifiedAt(), FelSettingsService.SIMULADO.equals(f.getMode()) && noVacio(resolucion) ? resolucion : null,
                f.getStatus(), f.getMode(), f.getLastError(), f.getPhrases(), f.getCertifierName(), f.getCertifierNit());
    }

    private String ajuste(Long companyId, String clave) {
        return settings.findByCompanyIdAndSettingKey(companyId, clave)
                .map(s -> s.getSettingValue())
                .filter(SaleTicketService::noVacio)
                .map(String::trim)
                .orElse(null);
    }

    private static void fila(StringBuilder sb, String izq, String der) {
        sb.append("<tr><td class=\"n\">").append(esc(izq)).append("</td><td class=\"d\">").append(esc(der)).append("</td></tr>");
    }

    static String nombreTipo(String docType) {
        if (docType == null) return "VENTA";
        return switch (docType.toUpperCase(Locale.ROOT)) {
            case "FACT", "FCAM" -> "FACTURA";
            case "NCRE" -> "NOTA DE CRÉDITO";
            case "NDEB" -> "NOTA DE DÉBITO";
            case "RECI" -> "RECIBO";
            default -> docType.toUpperCase(Locale.ROOT);
        };
    }

    private static String nombreDocumento(SaleDtos.Ticket t) {
        String tipo = nombreTipo(t.docType());
        String titulo = tipo.charAt(0) + tipo.substring(1).toLowerCase(Locale.ROOT);
        return noVacio(t.docNumber()) ? titulo + " " + t.docNumber() : titulo;
    }

    static String quetzales(BigDecimal v) {
        DecimalFormat f = new DecimalFormat("#,##0.00", DecimalFormatSymbols.getInstance(Locale.US));
        return "Q " + f.format(cero(v).setScale(2, RoundingMode.HALF_UP));
    }

    private static String num(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static BigDecimal cero(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    private static String primero(String... vs) {
        for (String v : vs) if (noVacio(v)) return v.trim();
        return null;
    }

    private static boolean noVacio(String s) { return s != null && !s.isBlank(); }

    private static String nn(String s) { return s == null ? "" : s; }

    static String esc(String v) {
        if (v == null) return "";
        return v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
