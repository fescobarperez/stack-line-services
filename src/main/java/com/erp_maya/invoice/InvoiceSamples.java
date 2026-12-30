package com.erp_maya.invoice;

import com.erp_maya.fel.service.FelSettingsService;
import com.erp_maya.fel.service.FelStatus;
import com.erp_maya.pos.dto.SaleDtos;
import io.micronaut.core.annotation.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;

/**
 * Ventas inventadas para ver un diseño antes de publicarlo. Pasan por el mismo dibujo que las
 * reales y todas dicen que son de prueba: impresas no se confunden con una factura.
 */
public final class InvoiceSamples {

    public static final String NORMAL = "normal";
    /** Más productos de los que caben en una hoja. */
    public static final String LONG = "long";
    public static final String NOTE = "note";
    public static final String VOIDED = "voided";
    public static final String PENDING = "pending";
    public static final List<String> ALL = List.of(NORMAL, LONG, NOTE, VOIDED, PENDING);

    private static final Instant FECHA = Instant.parse("2026-12-29T16:15:00Z");
    private static final BigDecimal IVA = new BigDecimal("12");
    private static final InvoiceLook.Logo LOGO = new InvoiceLook.Logo(logo(), 280, 140);
    private static final InvoiceIssuer EMPRESA = new InvoiceIssuer("Comercial El Ejemplo", "El Ejemplo, S.A.", "0000000-0",
            "4a. avenida 10-20, zona 1, Guatemala", "0000-0000", "Central");

    private InvoiceSamples() {}

    public static String html(InvoiceStyle style, String caso) {
        return InvoiceDocument.html(ticket(caso), look(style), null);
    }

    /** La venta de ejemplo como la emitiría una empresa de verdad. */
    public static String html(InvoiceLook look, InvoiceIssuer empresa) {
        return InvoiceDocument.html(ticket(NORMAL, empresa), look, null);
    }

    static InvoiceLook look(InvoiceStyle style) {
        return new InvoiceLook(style, LOGO, null, null);
    }

    static SaleDtos.Ticket ticket(String caso) { return ticket(caso, EMPRESA); }

    private static SaleDtos.Ticket ticket(String caso, InvoiceIssuer e) {
        boolean nota = NOTE.equals(caso);
        List<SaleDtos.TicketLine> una = List.of(
                renglon("CEM-0042", "Cemento gris 42.5 kg", "10", "saco", "89.00", "40.00"),
                renglon("CLA-0310", "Clavo de 3 pulgadas", "5", "lb", "9.50", null),
                renglon("TUB-0012", "Tubo PVC de media pulgada para agua potable, 6 metros", "6", "unidad", "24.75", null));
        List<SaleDtos.TicketLine> lineas = new ArrayList<>(nota ? una.subList(0, 1) : una);
        if (LONG.equals(caso)) for (int i = 0; i < 13; i++) lineas.addAll(una);
        BigDecimal total = lineas.stream().map(SaleDtos.TicketLine::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal base = total.divide(new BigDecimal("1.12"), 2, RoundingMode.HALF_UP);
        boolean anulada = VOIDED.equals(caso);
        return new SaleDtos.Ticket(null, nota ? "NCRE" : "FACT", nota ? "NCR-000018" : "FAC-000123", FECHA,
                e.tradeName(), e.tradeName().equals(e.legalName()) ? null : e.legalName(), e.nit() == null ? "" : e.nit(), e.address(), e.phone(), e.branchName(),
                "Ana López", "Cliente de Ejemplo, S.A.", "0000000-0", null,
                lineas, total, BigDecimal.ZERO, base, total.subtract(base), IVA, total,
                "tarjeta", false, fel(caso, nota ? "NCRE" : "FACT"),
                anulada ? "cancelled" : "paid", anulada ? FECHA : null, anulada ? "Error en los datos del cliente" : null,
                List.of(new SaleDtos.TicketPayment("tarjeta", total, "004512")),
                nota ? "0F1E2D3C-987654321" : null, nota ? "Devolución de producto" : null, null, null);
    }

    private static SaleDtos.TicketLine renglon(String codigo, String nombre, String cantidad, String unidad, String precio, @Nullable String descuento) {
        BigDecimal rebaja = descuento == null ? BigDecimal.ZERO : new BigDecimal(descuento);
        BigDecimal total = new BigDecimal(cantidad).multiply(new BigDecimal(precio)).subtract(rebaja);
        return new SaleDtos.TicketLine(nombre, new BigDecimal(cantidad), unidad, new BigDecimal(precio), rebaja, total,
                descuento == null ? "none" : "manual", codigo);
    }

    private static SaleDtos.TicketFel fel(String caso, String tipo) {
        if (PENDING.equals(caso)) {
            return new SaleDtos.TicketFel(tipo, null, null, null, null, null, FelStatus.PENDIENTE, FelSettingsService.PRUEBAS, null, null, null, null);
        }
        return new SaleDtos.TicketFel(tipo, "0A1B2C3D", "1234567890", "00000000-0000-0000-0000-000000000000", FECHA, null,
                VOIDED.equals(caso) ? FelStatus.ANULADO : FelStatus.AUTORIZADO, FelSettingsService.PRUEBAS, null,
                "Sujeto a pagos trimestrales ISR", "Certificador de ejemplo, S.A.", "0000000-0");
    }

    private static String logo() {
        try (InputStream in = InvoiceSamples.class.getResourceAsStream("/invoice/sample-logo.png")) {
            return "data:image/png;base64," + Base64.getEncoder().encodeToString(Objects.requireNonNull(in).readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
