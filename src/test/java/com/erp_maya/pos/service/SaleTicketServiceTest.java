package com.erp_maya.pos.service;

import com.erp_maya.pos.dto.SaleDtos;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El ticket sale con los datos de la venta, nunca con valores de ejemplo. */
class SaleTicketServiceTest {

    private static SaleDtos.Ticket ticket(SaleDtos.TicketFel fel, String docNumber) {
        return ticket(fel, docNumber, "efectivo", List.of());
    }

    private static SaleDtos.Ticket ticket(SaleDtos.TicketFel fel, String docNumber, String metodo,
                                          List<SaleDtos.TicketPayment> pagos) {
        return new SaleDtos.Ticket(7L, "FACT", docNumber, Instant.parse("2026-11-28T05:22:00Z"),
                "Madera Viva", "Madera Viva, S.A.", "1234567-8", "Km 15 <Carretera>", "+502 3050 8989",
                "Central", "Ana López", "Juan Pérez", "CF", null,
                List.of(new SaleDtos.TicketLine("Pérgola & deck", new BigDecimal("2.000"), "m2",
                        new BigDecimal("560"), new BigDecimal("20"), new BigDecimal("1100"), "manual")),
                new BigDecimal("1120"), new BigDecimal("20"), new BigDecimal("982.14"), new BigDecimal("117.86"),
                new BigDecimal("12"), new BigDecimal("1100"), metodo, false, fel, "paid", null, null, pagos, null, null, null, null);
    }

    @Test
    void elTicketLlevaLosDatosRealesEscapados() {
        String html = SaleTicketService.xhtml(ticket(null, "FAC-000123"));
        assertTrue(html.contains("Madera Viva, S.A."));
        assertTrue(html.contains("NIT 1234567-8 · Tel +502 3050 8989"));
        assertTrue(html.contains("Km 15 &lt;Carretera&gt;"), "la dirección se escapa");
        assertTrue(html.contains("Pérgola &amp; deck"));
        assertTrue(html.contains("Ana López"));
        assertTrue(html.contains("FACTURA") && html.contains("FAC-000123"));
        assertTrue(html.contains("28/11/2026 23:22") || html.contains("27/11/2026 23:22"), "hora de Guatemala");
        assertTrue(html.contains("2 m2 x Q 560.00 · desc. Q 20.00"));
        assertTrue(html.contains("Q 1,100.00"));
        assertTrue(html.contains("EFECTIVO"));
        // Sin certificación no se inventa una autorización.
        assertTrue(html.contains("Documento sin certificación FEL"));
        assertFalse(html.contains("Autorización SAT"));
        assertFalse(html.contains("Stackline · TIENDA"));
    }

    @Test
    void conFelMuestraSuAutorizacion() {
        var fel = new SaleDtos.TicketFel("FACT", "A", "00123", "ABC123", Instant.now(), "2026-1-2",
                "autorizado", "simulado", null, null, null, null);
        String html = SaleTicketService.xhtml(ticket(fel, "FAC-000123"));
        assertTrue(html.contains("Serie A · No. 00123"));
        assertTrue(html.contains("Autorización SAT: ABC123"));
        assertTrue(html.contains("Resol. SAT 2026-1-2"));
    }

    @Test
    void generaUnPdf() throws Exception {
        SaleTicketService s = new SaleTicketService(null, null, null, null, null, null, null);
        byte[] pdf = s.pdf(ticket(null, "FAC-000123"));
        assertTrue(pdf.length > 500);
        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
    }

    @Test
    void nombreDeArchivoLimpio() {
        assertEquals("Ticket-FAC-000123.pdf", SaleTicketService.archivo(ticket(null, "FAC-000123")));
        assertEquals("Ticket-A_1_2.pdf", SaleTicketService.archivo(ticket(null, "A/1 2")));
        assertEquals("Ticket-venta-7.pdf", SaleTicketService.archivo(ticket(null, null)));
    }

    @Test
    void tiposDeDocumentoYMontos() {
        assertEquals("FACTURA", SaleTicketService.nombreTipo("FACT"));
        assertEquals("NOTA DE CRÉDITO", SaleTicketService.nombreTipo("ncre"));
        assertEquals("Q 1,234.50", SaleTicketService.quetzales(new BigDecimal("1234.5")));
        assertEquals("Q 0.00", SaleTicketService.quetzales(null));
    }

    @Test
    void elRolloCreceConLasLineas() {
        int una = SaleTicketService.altoMm(ticket(null, "X"));
        assertTrue(una >= 150 && una < 200);
    }

    @Test
    void unaVentaAnuladaLoDiceEnElTicket() {
        SaleDtos.Ticket t = ticket(null, "FAC-000123");
        SaleDtos.Ticket anulada = new SaleDtos.Ticket(t.saleId(), t.docType(), t.docNumber(), t.saleDate(), t.companyName(),
                t.legalName(), t.companyNit(), t.companyAddress(), t.companyPhone(), t.branchName(),
                t.cashier(), t.clientName(), t.clientNit(), t.clientEmail(), t.lines(), t.subtotal(), t.discountTotal(),
                t.taxableBase(), t.tax(), t.taxRate(), t.total(), t.paymentMethod(), t.credit(), t.fel(),
                "cancelled", Instant.now(), "Error en el precio", t.payments(), null, null, null, null);
        String html = SaleTicketService.xhtml(anulada);
        assertTrue(html.contains("*** ANULADA ***"));
        assertTrue(html.contains("Motivo: Error en el precio"));
        assertFalse(SaleTicketService.xhtml(t).contains("ANULADA"));
    }

    @Test
    void unaNotaDeCreditoDiceQueFacturaModificaYNoDaLasGracias() throws Exception {
        SaleDtos.Ticket t = ticket(null, "NCR-000004");
        SaleDtos.Ticket nota = new SaleDtos.Ticket(t.saleId(), "NCRE", t.docNumber(), t.saleDate(), t.companyName(),
                t.legalName(), t.companyNit(), t.companyAddress(), t.companyPhone(), t.branchName(),
                t.cashier(), t.clientName(), t.clientNit(), t.clientEmail(), t.lines(), t.subtotal(), t.discountTotal(),
                t.taxableBase(), t.tax(), t.taxRate(), t.total(), "credito", true, t.fel(),
                "paid", null, null, t.payments(), "FAC-000044", "Llegó golpeada & rayada", null, null);
        String html = SaleTicketService.xhtml(nota);
        assertTrue(html.contains("NOTA DE CRÉDITO"));
        assertTrue(html.contains("Modifica") && html.contains("FAC-000044"));
        assertTrue(html.contains("Llegó golpeada &amp; rayada"));
        assertTrue(html.contains("Devuelto en") && html.contains("SU CUENTA"));
        assertFalse(html.contains("GRACIAS"));
        assertFalse(html.contains("class=\"sep\"></div></body>"), "sin despedida no queda una raya suelta");
        assertTrue(SaleTicketService.altoMm(nota) > SaleTicketService.altoMm(t));
        byte[] pdf = new SaleTicketService(null, null, null, null, null, null, null).pdf(nota);
        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));

        String venta = SaleTicketService.xhtml(t);
        assertTrue(venta.contains("GRACIAS POR SU COMPRA") && !venta.contains("Modifica"));
    }

    @Test
    void unNombreLargoNoSacaDelPapelElNumeroNiElNit() throws Exception {
        SaleDtos.Ticket t = ticket(null, "NCR-000008");
        SaleDtos.Ticket nota = new SaleDtos.Ticket(t.saleId(), "NCRE", t.docNumber(), t.saleDate(), t.companyName(),
                t.legalName(), t.companyNit(), t.companyAddress(), t.companyPhone(), t.branchName(),
                t.cashier(), "Distribuidora de Materiales y Acabados Las Flores de Occidente, Sociedad Anónima", "7654321-0",
                t.clientEmail(), t.lines(), t.subtotal(), t.discountTotal(), t.taxableBase(), t.tax(), t.taxRate(), t.total(),
                "credito", true, t.fel(), "paid", null, null, t.payments(), "FAC-000048",
                "El cliente devolvió la mitad del pedido porque llegó con la madera rayada", null, null);
        byte[] pdf = new SaleTicketService(null, null, null, null, null, null, null).pdf(nota);
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            assertEquals(1, doc.getNumberOfPages(), "cabe en un solo rollo");
            float ancho = doc.getPage(0).getMediaBox().getWidth();
            float[] borde = {0};
            PDFTextStripper lector = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition letra) {
                    borde[0] = Math.max(borde[0], letra.getXDirAdj() + letra.getWidthDirAdj());
                    super.processTextPosition(letra);
                }
            };
            String texto = lector.getText(doc);
            assertTrue(borde[0] <= ancho, "la última letra llega a " + borde[0] + " y el papel mide " + ancho);
            assertTrue(texto.contains("NCR-000008") && texto.contains("7654321-0") && texto.contains("FAC-000048"), texto);
        }
    }

    private static SaleDtos.Ticket alCredito(boolean enLaCaja, String estado) {
        SaleDtos.Ticket t = ticket(null, "FAC-000130", "credito", List.of());
        return new SaleDtos.Ticket(t.saleId(), t.docType(), t.docNumber(), t.saleDate(), t.companyName(), t.legalName(),
                t.companyNit(), t.companyAddress(), t.companyPhone(), t.branchName(), t.cashier(),
                "Constructora Las Flores de Occidente, Sociedad Anónima", "7654321-0", null, t.lines(), t.subtotal(), t.discountTotal(),
                t.taxableBase(), t.tax(), t.taxRate(), t.total(), "credito", true, null, estado, null, null, List.of(), null, null, null,
                new SaleDtos.TicketCredit(LocalDate.of(2027, 1, 28), enLaCaja));
    }

    @Test
    void alCreditoDiceCuandoVenceYLlevaDondeFirmar() throws Exception {
        SaleDtos.Ticket t = alCredito(true, "paid");
        String html = SaleTicketService.xhtml(t);
        assertTrue(html.contains("CRÉDITO") && html.contains("Al crédito, vence el 28/01/2027"), html);
        assertTrue(html.contains("Recibí conforme: Constructora Las Flores"));
        try (PDDocument doc = Loader.loadPDF(new SaleTicketService(null, null, null, null, null, null, null).pdf(t))) {
            assertEquals(1, doc.getNumberOfPages(), "cabe en un solo rollo");
        }
        // La factura de un proyecto dice cuándo vence, pero no se firma en el mostrador.
        String proyecto = SaleTicketService.xhtml(alCredito(false, "paid"));
        assertTrue(proyecto.contains("vence el 28/01/2027") && !proyecto.contains("Recibí conforme"));
        assertFalse(SaleTicketService.xhtml(alCredito(true, "cancelled")).contains("Recibí conforme"));
        String contado = SaleTicketService.xhtml(ticket(null, "FAC-000131"));
        assertFalse(contado.contains("vence el") || contado.contains("Recibí conforme"));
    }

    private static SaleDtos.TicketPayment pago(String metodo, String monto, String ref) {
        return new SaleDtos.TicketPayment(metodo, new BigDecimal(monto), ref);
    }

    @Test
    void elPagoDivididoSeDesglosa() {
        SaleDtos.Ticket t = ticket(null, "FAC-000124", "mixto",
                List.of(pago("efectivo", "600", null), pago("tarjeta", "500", "4455")));
        String html = SaleTicketService.xhtml(t);
        assertTrue(html.contains("MIXTO"));
        assertTrue(html.contains("Efectivo</td><td class=\"r s\">Q 600.00"), html);
        assertTrue(html.contains("Tarjeta · Ref. 4455</td><td class=\"r s\">Q 500.00"));
        assertTrue(SaleTicketService.altoMm(t) > SaleTicketService.altoMm(ticket(null, "X")), "el rollo crece con el desglose");
    }

    @Test
    void unSoloPagoSeDetallaSoloConReferencia() {
        assertTrue(SaleTicketService.desglose(ticket(null, "X", "tarjeta", List.of(pago("tarjeta", "1100", null)))).isEmpty());
        String html = SaleTicketService.xhtml(ticket(null, "X", "transferencia", List.of(pago("transferencia", "1100", "TRX-9"))));
        assertTrue(html.contains("Transferencia · Ref. TRX-9"));
        assertEquals("Tarjeta", SaleTicketService.etiquetaPago("TARJETA"));
    }

    @Test
    void elSaldoAFavorAplicadoNoSeLeeComoDescuento() {
        SaleDtos.Ticket base = ticket(null, "X");
        SaleDtos.Ticket t = new SaleDtos.Ticket(base.saleId(), base.docType(), base.docNumber(), base.saleDate(),
                base.companyName(), base.legalName(), base.companyNit(), base.companyAddress(), base.companyPhone(),
                base.branchName(), base.cashier(), base.clientName(), base.clientNit(),
                base.clientEmail(), List.of(new SaleDtos.TicketLine("Consulta", BigDecimal.ONE, null,
                        new BigDecimal("250"), new BigDecimal("50"), new BigDecimal("200"), "anticipo")),
                base.subtotal(), base.discountTotal(), base.taxableBase(), base.tax(), base.taxRate(), base.total(),
                base.paymentMethod(), false, null, "paid", null, null, List.of(), null, null, null, null);
        String html = SaleTicketService.xhtml(t);
        assertTrue(html.contains("1 u x Q 250.00 · anticipo Q 50.00"));
        assertFalse(html.contains("desc. Q 50.00"));
    }

    @Test
    void elCanjeDePuntosVaApartePorQueNoEsUnDescuentoDeLaCaja() {
        SaleDtos.Ticket b = ticket(null, "FAC-000124");
        // Q 20 de descuento más Q 15.50 por 155 puntos.
        SaleDtos.Ticket t = new SaleDtos.Ticket(b.saleId(), b.docType(), b.docNumber(), b.saleDate(), b.companyName(),
                b.legalName(), b.companyNit(), b.companyAddress(), b.companyPhone(), b.branchName(),
                b.cashier(), b.clientName(), b.clientNit(), b.clientEmail(), b.lines(), b.subtotal(), new BigDecimal("35.50"),
                b.taxableBase(), b.tax(), b.taxRate(), b.total(), b.paymentMethod(), false, null, "paid", null, null,
                b.payments(), null, null, new SaleDtos.TicketLoyalty(108, 155, new BigDecimal("15.50"), 73), null);
        String html = SaleTicketService.xhtml(t);
        assertTrue(html.contains("Descuento</td><td class=\"d\">-Q 20.00"));
        assertTrue(html.contains("Canje de 155 puntos</td><td class=\"d\">-Q 15.50"));
        assertTrue(html.contains("Puntos ganados</td><td class=\"d\">108"));
        assertTrue(html.contains("Puntos disponibles</td><td class=\"d\">73"));
        assertFalse(SaleTicketService.xhtml(b).contains("Puntos"));
    }
}
