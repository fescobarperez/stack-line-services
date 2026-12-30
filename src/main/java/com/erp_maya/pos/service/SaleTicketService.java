package com.erp_maya.pos.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.domain.FelDocument;
import com.erp_maya.fel.repository.FelDocumentRepository;
import com.erp_maya.fel.service.FelSettingsService;
import com.erp_maya.fel.service.FelStatus;
import com.erp_maya.invoice.InvoiceDocument;
import com.erp_maya.invoice.InvoiceIssuer;
import com.erp_maya.invoice.InvoiceLook;
import com.erp_maya.invoice.InvoiceText;
import com.erp_maya.invoice.service.InvoiceIssuers;
import com.erp_maya.invoice.service.InvoiceLooks;
import com.erp_maya.loyalty.repository.LoyaltyAccountRepository;
import com.erp_maya.mail.service.MailService;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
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
 * certificación. Cómo se ve lo decide {@link InvoiceDocument}.
 */
@Singleton
public class SaleTicketService {

    private final SaleRepository sales;
    private final FelDocumentRepository felDocuments;
    private final InvoiceIssuers emisores;
    private final InvoiceLooks looks;
    private final CompanySettingRepository settings;
    private final MailService mail;
    private final LoyaltyAccountRepository loyalty;
    private final TenantContext tenant;

    public SaleTicketService(SaleRepository sales, FelDocumentRepository felDocuments,
                             InvoiceIssuers emisores, InvoiceLooks looks, CompanySettingRepository settings,
                             MailService mail, LoyaltyAccountRepository loyalty, TenantContext tenant) {
        this.loyalty = loyalty;
        this.sales = sales;
        this.felDocuments = felDocuments;
        this.emisores = emisores;
        this.looks = looks;
        this.settings = settings;
        this.mail = mail;
        this.tenant = tenant;
    }

    @Transactional
    public SaleDtos.Ticket ticket(Long saleId) {
        Long companyId = tenant.getCompanyId();
        Sale s = sales.findByIdAndCompanyId(saleId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Venta " + saleId + " no encontrada"));
        // Lo que decía el día en que se emitió: mudarse o cambiar de nombre no cambia una factura ya entregada.
        InvoiceIssuer emisor = looks.emisor(s.getInvoiceLookId());
        if (emisor == null) emisor = emisores.actual(companyId, s.getBranch());
        // La razón social va debajo del nombre comercial solo si es distinta.
        String comercial = emisor.tradeName();
        String razon = emisor.legalName();

        // El subtotal del ticket es la suma de las líneas tal como se cobraron
        // (IVA incluido). sales.subtotal guarda la base sin IVA y, impreso
        // arriba del total, se leería como si faltara dinero.
        BigDecimal sumaLineas = BigDecimal.ZERO;
        List<SaleDtos.TicketLine> lineas = new ArrayList<>();
        for (SaleItem i : s.getItems()) {
            sumaLineas = sumaLineas.add(cero(i.getLineTotal()));
            String nombre = noVacio(i.description()) ? i.description() : "Servicio";
            lineas.add(new SaleDtos.TicketLine(nombre, i.getQuantity(), i.unitLabel(), i.getUnitPrice(),
                    i.getDiscount(), i.getLineTotal(), i.getDiscountSource(), i.code()));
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
                deLaSat && noVacio(dte.getIssuerNit()) ? dte.getIssuerNit() : emisor.nit() == null ? "" : emisor.nit(),
                emisor.address(), emisor.phone(),
                emisor.branchName(),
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
                        .map(Sale::visibleNumber).orElse(null),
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
     * La factura lista para verla o imprimirla, con los datos de los que salió: juntos,
     * para que la pantalla no diga «en proceso» sobre un papel que ya trae la autorización.
     *
     * Recibe el ticket ya armado y no el id: {@link #ticket} es la única parte que necesita
     * transacción, y llamarla desde aquí no pasaría por el proxy de Micronaut.
     */
    public SaleDtos.Document documento(SaleDtos.Ticket t, @Nullable BigDecimal recibido) {
        InvoiceLook look = looks.deLaVenta(t.saleId(), tenant.getCompanyId());
        return new SaleDtos.Document(t, InvoiceDocument.html(t, look, recibido), look.style().paper());
    }

    /** La misma factura, en PDF. */
    public byte[] pdf(SaleDtos.Ticket t) {
        return InvoiceDocument.pdf(t, looks.deLaVenta(t.saleId(), tenant.getCompanyId()));
    }

    /** Manda el ticket en PDF al correo indicado, con el SMTP de la empresa. */
    public MailService.Resultado enviar(SaleDtos.Ticket t, String para) {
        byte[] adjunto = pdf(t);
        String doc = nombreDocumento(t);
        String asunto = doc + " · " + t.companyName();
        boolean nota = SaleService.resta(t.docType());
        String cuerpo = "<p>Hola" + (noVacio(t.clientName()) && !"Consumidor final".equals(t.clientName())
                ? " " + InvoiceText.esc(t.clientName()) : "") + ",</p>"
                + "<p>Adjuntamos " + (nota ? "la" : "el comprobante de su compra") + " <b>" + InvoiceText.esc(doc) + "</b> por <b>"
                + InvoiceText.quetzales(t.total()) + "</b>.</p>"
                + "<p>" + (nota ? "" : "¡Gracias por su compra!<br>") + InvoiceText.esc(t.companyName()) + "</p>";
        return mail.enviar(para.trim(), asunto, cuerpo, adjunto, archivo(t));
    }

    /** Nombre del archivo PDF: el número del documento, sin caracteres raros. */
    public static String archivo(SaleDtos.Ticket t) {
        String numero = InvoiceText.numero(t);
        String base = noVacio(numero) ? numero : "venta-" + t.saleId();
        return "Ticket-" + base.replaceAll("[^A-Za-z0-9._-]", "_") + ".pdf";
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

    private static String nombreDocumento(SaleDtos.Ticket t) {
        String tipo = InvoiceText.nombreTipo(t.docType());
        String titulo = tipo.charAt(0) + tipo.substring(1).toLowerCase(Locale.ROOT);
        String numero = InvoiceText.numero(t);
        return noVacio(numero) ? titulo + " " + numero : titulo;
    }

    private static BigDecimal cero(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    private static boolean noVacio(String s) { return s != null && !s.isBlank(); }
}
