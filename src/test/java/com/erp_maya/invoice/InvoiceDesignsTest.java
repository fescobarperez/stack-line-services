package com.erp_maya.invoice;

import com.erp_maya.pos.dto.SaleDtos;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Un diseño cambia cómo se ve la factura, nunca lo que la factura tiene que decir. */
class InvoiceDesignsTest {

    private static final InvoiceOptions TODO = new InvoiceOptions("#1d6b57", false, true, true, true, true, true, true, false, true, null);
    private static final InvoiceOptions NADA = new InvoiceOptions("#1d6b57", false, false, false, false, false, false, false, true, false, null);

    /** Todos los papeles con todas sus bases, con todo puesto y con todo quitado. */
    private static List<InvoiceStyle> todos() {
        List<InvoiceStyle> l = new ArrayList<>();
        InvoiceStyle.BASES.forEach((papel, bases) -> bases.forEach(b -> {
            l.add(new InvoiceStyle(papel, b, TODO));
            l.add(new InvoiceStyle(papel, b, NADA));
        }));
        return l;
    }

    private static String html(InvoiceStyle s, String caso) { return InvoiceSamples.html(s, caso); }

    private static String pdf(InvoiceStyle s, String caso) throws IOException {
        try (PDDocument d = Loader.loadPDF(InvoiceDocument.pdf(InvoiceSamples.ticket(caso), InvoiceSamples.look(s)))) {
            return new PDFTextStripper().getText(d).replaceAll("\\s+", " ");
        }
    }

    private static int hojas(InvoiceStyle s, String caso) throws IOException {
        try (PDDocument d = Loader.loadPDF(InvoiceDocument.pdf(InvoiceSamples.ticket(caso), InvoiceSamples.look(s)))) {
            return d.getNumberOfPages();
        }
    }

    @Test
    void loFiscalVaEnTodosAunqueSeLesQuiteTodo() throws IOException {
        for (InvoiceStyle s : todos()) {
            String papel = pdf(s, InvoiceSamples.NORMAL);
            for (String dato : List.of("Comercial El Ejemplo", "El Ejemplo, S.A.", "4a. avenida 10-20", "NIT 0000000-0", "Cliente de Ejemplo, S.A.",
                    "FACTURA", "29/12/2026 10:15", "Serie 0A1B2C3D", "No. 1234567890", "Autorización SAT", "Q 1,046.00", "Gravable",
                    "Q 933.93", "IVA 12%", "Q 112.07", "Certificador de ejemplo, S.A.", "Certificada: 29/12/2026", "Sujeto a pagos trimestrales ISR",
                    "DOCUMENTO DE PRUEBA, SIN VALIDEZ FISCAL")) {
                assertTrue(papel.contains(dato), s + " no dice «" + dato + "»: " + papel);
            }
        }
    }

    /** El cliente la pide y la busca en la SAT con su serie y su número; el correlativo del ERP no le sirve. */
    @Test
    void seIdentificaConLaSerieYElNumeroDeLaSat() throws IOException {
        for (InvoiceStyle s : todos()) {
            String papel = pdf(s, InvoiceSamples.NORMAL);
            String arriba = papel.substring(0, papel.indexOf("DESCRIPCIÓN"));
            assertTrue(arriba.contains("Serie 0A1B2C3D") && arriba.matches("(?s).*(No\\.|Número) 1234567890.*"), s + ": " + arriba);
            assertFalse(papel.contains("FAC-000123"), s + " todavía lleva el correlativo: " + papel);
            assertTrue(html(s, InvoiceSamples.NORMAL).contains("<title>FACTURA 0A1B2C3D-1234567890</title>"), s.toString());
            assertTrue(pdf(s, InvoiceSamples.PENDING).contains("FAC-000123"), "mientras no contesta la SAT, es el único que tiene: " + s);
        }
    }

    @Test
    void losAvisosTampocoSeQuitan() throws IOException {
        for (InvoiceStyle s : todos()) {
            String anulada = pdf(s, InvoiceSamples.VOIDED);
            assertTrue(anulada.contains("ANULADA"), s.toString());
            assertEquals(!s.options().hideVoidReason(), anulada.contains("Motivo: Error en los datos del cliente"), "el motivo sí se puede quitar: " + s);
            assertFalse(anulada.contains("Recibí conforme"), "una anulada ya no se firma: " + s);
            assertTrue(pdf(s, InvoiceSamples.PENDING).contains("Factura en proceso de certificación. "), s.toString());
            String nota = pdf(s, InvoiceSamples.NOTE);
            for (String dato : List.of("NOTA DE CRÉDITO", "Modifica 0F1E2D3C-987654321", "Devolución de producto")) {
                assertTrue(nota.contains(dato), s + " no dice «" + dato + "»");
            }
            assertFalse(nota.contains("GRACIAS"), "una nota no agradece la compra: " + s);
        }
    }

    @Test
    void anuladaVaDondeLaPusoElDisenoYNuncaSeCorta() throws IOException {
        for (InvoiceStyle s : todos()) {
            for (InvoiceMark m : List.of(new InvoiceMark(50, 50, 60, -30), new InvoiceMark(70, 30, 40, 0), new InvoiceMark(100, 100, 40, 20),
                    new InvoiceMark(0, 0, 100, 90), new InvoiceMark(50, 98.5, 100, 0), new InvoiceMark(0, 100, 1, 180))) {
                InvoiceStyle suelta = con(s, s.options().voidFrame(), m);
                String donde = suelta.toString();
                assertFalse(html(suelta, InvoiceSamples.VOIDED).contains("class=\"anulada\"") || html(suelta, InvoiceSamples.VOIDED).contains("***"), "no va dos veces: " + donde);
                assertFalse(html(suelta, InvoiceSamples.NORMAL).contains("ANULADA"), "una vigente no la lleva: " + donde);
                try (PDDocument d = Loader.loadPDF(InvoiceDocument.pdf(InvoiceSamples.ticket(InvoiceSamples.VOIDED), InvoiceSamples.look(suelta)))) {
                    assertEquals(1, d.getNumberOfPages(), "no agrega una hoja: " + donde);
                    BufferedImage hoja = new PDFRenderer(d).renderImageWithDPI(0, 50.8f);   // 2 puntos por milímetro
                    boolean rollo = InvoiceStyle.ROLL_80.equals(s.paper()), media = InvoiceStyle.HALF_LETTER.equals(s.paper());
                    double izq = rollo ? 4 : media ? 12 : 14, arriba = rollo ? 0 : media ? 9 : 14;
                    double ancho = rollo ? 72 : 215.9 - 2 * izq, alto = rollo ? hoja.getHeight() / 2.0 : media ? 118.7 : 249.4;
                    double[] r = rojo(hoja, arriba);
                    // Completa: por muy en la orilla que se ponga, la tinta no llega al corte.
                    assertTrue(r[0] >= izq - 1 && r[1] <= izq + ancho + 1 && r[2] >= arriba - 1 && r[3] <= arriba + alto + 1, donde + " " + Arrays.toString(r));
                    double largo = Math.hypot(r[1] - r[0], r[3] - r[2]);
                    assertTrue(largo > 24, "se lee aunque se pida diminuta: " + donde + " " + largo);
                    if (m.x() == 50 && m.y() == 50 || m.x() == 70) {
                        assertEquals(izq + ancho * m.x() / 100, (r[0] + r[1]) / 2, s.options().hideVoidReason() ? 1.5 : 8, donde);
                        assertEquals(arriba + alto * m.y() / 100, (r[2] + r[3]) / 2, s.options().hideVoidReason() ? 1.5 : 8, donde);
                    }
                }
            }
        }
    }

    @Test
    void cadaHojaDeUnaAnuladaLlevaElMismoSelloUnaVez() throws IOException {
        for (InvoiceStyle papel : todos()) {
            if (InvoiceStyle.ROLL_80.equals(papel.paper())) continue;
            for (InvoiceMark m : Arrays.asList(null, new InvoiceMark(50, 45, 62, -20))) {
                InvoiceStyle s = con(papel, papel.options().voidFrame(), m);
                for (String muestra : List.of(InvoiceSamples.VOIDED, InvoiceSamples.LONG)) {
                    SaleDtos.Ticket t = anulada("Error", InvoiceSamples.ticket(muestra).lines());
                    try (PDDocument d = Loader.loadPDF(InvoiceDocument.pdf(t, InvoiceSamples.look(s)))) {
                        assertEquals(muestra.equals(InvoiceSamples.LONG), d.getNumberOfPages() > 1, s.toString());
                        String primera = null;
                        for (int hoja = 1; hoja <= d.getNumberOfPages(); hoja++) {
                            String donde = s + " " + muestra + " hoja " + hoja;
                            List<TextPosition> sello = sellos(d, hoja);
                            assertEquals("ANULADA".length(), sello.size(), "una vez, ni más ni menos: " + donde);
                            TextPosition a = sello.getFirst();
                            // El mismo: tamaño, giro y de izquierda a derecha donde el de la primera; suelto, también a la misma altura.
                            String como = "%.1f %.0f %.1f".formatted(a.getFontSizeInPt(), a.getDir(), a.getTextMatrix().getTranslateX())
                                    + a.getTextMatrix().getShearY() + (m == null ? "" : " %.1f".formatted(a.getTextMatrix().getTranslateY()));
                            if (primera == null) primera = como;
                            assertEquals(primera, como, donde);
                        }
                    }
                }
            }
        }
    }

    /** Las letras de cada «ANULADA» de una hoja, en el orden en que se dibujan: girada, al leerla se mezcla con lo que tapa. */
    private static List<TextPosition> sellos(PDDocument d, int hoja) throws IOException {
        List<TextPosition> letras = new ArrayList<>();
        PDFTextStripper lee = new PDFTextStripper() {
            @Override
            protected void processTextPosition(TextPosition letra) {
                letras.add(letra);
            }
        };
        lee.setStartPage(hoja);
        lee.setEndPage(hoja);
        lee.getText(d);
        String todo = letras.stream().map(TextPosition::getUnicode).collect(Collectors.joining());
        assertEquals(letras.size(), todo.length(), "una letra por signo");
        List<TextPosition> r = new ArrayList<>();
        for (int i = todo.indexOf("ANULADA"); i >= 0; i = todo.indexOf("ANULADA", i + 1)) r.addAll(letras.subList(i, i + "ANULADA".length()));
        return r;
    }

    /** De dónde a dónde hay tinta del aviso, en milímetros. */
    private static double[] rojo(BufferedImage hoja, double desde) {
        double[] r = {1e9, -1, 1e9, -1};
        for (int y = (int) (desde * 2); y < hoja.getHeight(); y++) {
            for (int x = 0; x < hoja.getWidth(); x++) {
                Color c = new Color(hoja.getRGB(x, y));
                if (c.getRed() < 150 || c.getGreen() > 110 || c.getBlue() > 110) continue;
                r[0] = Math.min(r[0], x / 2.0);
                r[1] = Math.max(r[1], x / 2.0);
                r[2] = Math.min(r[2], y / 2.0);
                r[3] = Math.max(r[3], y / 2.0);
            }
        }
        return r;
    }

    private static InvoiceStyle con(InvoiceStyle s, Boolean marco, InvoiceMark m) {
        InvoiceOptions o = s.options();
        return new InvoiceStyle(s.paper(), s.base(), new InvoiceOptions(o.color(), o.companyColor(), o.logo(), o.productCode(), o.discountColumn(),
                o.payment(), o.cashier(), o.signature(), o.hideVoidReason(), marco, m));
    }

    @Test
    void elMarcoDeAnuladaSePoneYSeQuitaYSinDecirloEsElDeCadaPapel() {
        for (String papel : InvoiceStyle.BASES.keySet()) {
            boolean rollo = InvoiceStyle.ROLL_80.equals(papel);
            InvoiceStyle s = new InvoiceStyle(papel, "classic", NADA);
            String porDefecto = html(con(s, null, null), InvoiceSamples.VOIDED);
            assertEquals(html(con(s, !rollo, null), InvoiceSamples.VOIDED), porDefecto, papel);
            assertTrue(porDefecto.contains(rollo ? "<div class=\"c anulada\">*** ANULADA ***</div>" : "<div class=\"anulada\"><b>ANULADA</b></div>"), "como hasta hoy: " + papel);
            assertTrue(html(con(s, true, null), InvoiceSamples.VOIDED).contains(rollo ? "border: 2px solid #b3261e; padding: 4px\"><div class=\"c anulada\">ANULADA</div></div>" : "<div class=\"anulada\"><b>"), papel);
            assertTrue(html(con(s, false, null), InvoiceSamples.VOIDED).contains(rollo ? "***" : "<div class=\"anulada\" style=\"border: 0; padding: 0\"><b>"), papel);
            InvoiceMark m = new InvoiceMark(50, 50, 50, 0);
            assertTrue(html(con(s, true, m), InvoiceSamples.VOIDED).contains("mm solid #b3261e"), papel);
            assertFalse(html(con(s, false, m), InvoiceSamples.VOIDED).contains("mm solid #b3261e"), papel);
            assertTrue(html(con(s, false, new InvoiceMark(50, 33.5, 40, -15)), InvoiceSamples.VOIDED).contains("data-mark=\"50,33.5,40,-15\""), "la consola la encuentra: " + papel);
        }
    }

    @Test
    void unMotivoLargoCabeConAnulada() throws IOException {
        String largo = "El cliente pidió la factura con otro NIT y otra dirección; ".repeat(5).substring(0, 290);
        SaleDtos.Ticket t = anulada(largo, InvoiceSamples.ticket(InvoiceSamples.VOIDED).lines());
        for (String papel : InvoiceStyle.BASES.keySet()) {
            InvoiceStyle s = con(new InvoiceStyle(papel, "classic", TODO), null, new InvoiceMark(50, 95, 30, 0));
            try (PDDocument d = Loader.loadPDF(InvoiceDocument.pdf(t, InvoiceSamples.look(s)))) {
                assertEquals(1, d.getNumberOfPages(), papel);
                assertTrue(new PDFTextStripper().getText(d).replaceAll("\\s+", "").contains(largo.replaceAll("\\s+", "")), papel);
            }
        }
    }

    @Test
    void cadaOpcionQuitaSoloLoSuyo() {
        for (String papel : InvoiceStyle.BASES.keySet()) {
            String con = html(new InvoiceStyle(papel, "classic", TODO), InvoiceSamples.NORMAL);
            String sin = html(new InvoiceStyle(papel, "classic", NADA), InvoiceSamples.NORMAL);
            for (String dato : List.of("<img ", "CEM-0042", "Pago: TARJETA", "Ana López", "Recibí conforme")) {
                assertTrue(con.contains(dato), papel + " con «" + dato + "»");
                assertFalse(sin.contains(dato), papel + " sin «" + dato + "»");
            }
            assertTrue(sin.contains("Q 40.00"), "sin su columna el descuento se dice igual, o el renglón no cuadra: " + papel);
        }
    }

    @Test
    void sinFormaDePagoElCreditoSigueDiciendoCuandoVenceYSeFirma() {
        SaleDtos.Ticket t = InvoiceSamples.ticket(InvoiceSamples.NORMAL);
        SaleDtos.Ticket fiada = new SaleDtos.Ticket(t.saleId(), t.docType(), t.docNumber(), t.saleDate(), t.companyName(), t.legalName(),
                t.companyNit(), t.companyAddress(), t.companyPhone(), t.branchName(), t.cashier(), t.clientName(), t.clientNit(), t.clientEmail(),
                t.lines(), t.subtotal(), t.discountTotal(), t.taxableBase(), t.tax(), t.taxRate(), t.total(), "credito", true, t.fel(), t.status(),
                null, null, List.of(), null, null, null, new SaleDtos.TicketCredit(LocalDate.of(2027, 1, 28), true));
        for (String papel : InvoiceStyle.BASES.keySet()) {
            String html = InvoiceDocument.html(fiada, new InvoiceLook(new InvoiceStyle(papel, "classic", NADA), null, null, null), null);
            assertTrue(html.contains("Al crédito, vence el 28/01/2027") && html.contains("Recibí conforme"), papel);
            assertFalse(html.contains("Pago: "), papel);
        }
    }

    @Test
    void unaVentaDeTresProductosCabeEnUnaHojaYUnaLargaSeNumera() throws IOException {
        for (InvoiceStyle s : todos()) {
            if (InvoiceStyle.ROLL_80.equals(s.paper())) {
                assertEquals(1, hojas(s, InvoiceSamples.LONG), "un rollo no se parte: " + s);
                continue;
            }
            for (String caso : List.of(InvoiceSamples.NORMAL, InvoiceSamples.VOIDED)) assertEquals(1, hojas(s, caso), s + " " + caso);
            int n = hojas(s, InvoiceSamples.LONG);
            String texto = pdf(s, InvoiceSamples.LONG);
            assertTrue(n > 1 && texto.contains("Página " + n + " de " + n), s.toString());
            assertTrue(texto.split("DESCRIPCIÓN", -1).length - 1 > 1, "los títulos se repiten en cada hoja: " + s);
            assertTrue(texto.split("FACTURA 0A1B2C3D-1234567890", -1).length - 1 >= n, "una hoja suelta dice de qué factura es: " + s);
        }
    }

    /** Una última hoja con solo lo de la SAT no diría ni cuánto es: sea cual sea el largo, va con el total. */
    @Test
    void loFiscalNuncaSeQuedaSoloEnLaUltimaHoja() throws IOException {
        List<SaleDtos.TicketLine> una = InvoiceSamples.ticket(InvoiceSamples.NORMAL).lines();
        for (InvoiceStyle s : todos()) {
            if (InvoiceStyle.ROLL_80.equals(s.paper()) || s.options().equals(NADA)) continue;
            List<SaleDtos.TicketLine> lineas = new ArrayList<>();
            for (int i = 0; i < 30; i++) {
                lineas.add(una.get(i % una.size()));
                try (PDDocument d = Loader.loadPDF(InvoiceDocument.pdf(venta(InvoiceSamples.NORMAL, "FAC-000123", lineas), InvoiceSamples.look(s)))) {
                    PDFTextStripper ultima = new PDFTextStripper();
                    ultima.setStartPage(d.getNumberOfPages());
                    String texto = ultima.getText(d);
                    assertTrue(texto.contains("Autorización SAT") && texto.contains("Gravable"), s + " con " + lineas.size() + ": " + texto);
                }
            }
        }
    }

    @Test
    void enLasHojasNoSeParteUnNumeroNiElEstiloSeRompeConElDelDocumento() {
        for (String papel : List.of(InvoiceStyle.LETTER, InvoiceStyle.HALF_LETTER)) {
            InvoiceStyle s = new InvoiceStyle(papel, "classic", TODO);
            assertTrue(html(s, InvoiceSamples.NORMAL).contains("<span class=\"n\">NIT 0000000-0</span> · <span class=\"n\">Tel 0000-0000</span>"), papel);
            SaleDtos.Ticket raro = venta(InvoiceSamples.PENDING, "A\"}</style>\\1", InvoiceSamples.ticket(InvoiceSamples.NORMAL).lines());
            String html = InvoiceDocument.html(raro, InvoiceSamples.look(s), null);
            assertTrue(html.contains("content: \"FACTURA A/style1\""), papel);
            assertEquals(1, html.split("</style>", -1).length - 1, papel);
        }
    }

    private static SaleDtos.Ticket anulada(String motivo, List<SaleDtos.TicketLine> lineas) {
        SaleDtos.Ticket t = InvoiceSamples.ticket(InvoiceSamples.VOIDED);
        return new SaleDtos.Ticket(t.saleId(), t.docType(), t.docNumber(), t.saleDate(), t.companyName(), t.legalName(), t.companyNit(),
                t.companyAddress(), t.companyPhone(), t.branchName(), t.cashier(), t.clientName(), t.clientNit(), t.clientEmail(), lineas,
                t.subtotal(), t.discountTotal(), t.taxableBase(), t.tax(), t.taxRate(), t.total(), t.paymentMethod(), t.credit(), t.fel(),
                t.status(), t.voidedAt(), motivo, t.payments(), null, null, null, null);
    }

    private static SaleDtos.Ticket venta(String caso, String numero, List<SaleDtos.TicketLine> lineas) {
        SaleDtos.Ticket t = InvoiceSamples.ticket(caso);
        return new SaleDtos.Ticket(t.saleId(), t.docType(), numero, t.saleDate(), t.companyName(), t.legalName(), t.companyNit(),
                t.companyAddress(), t.companyPhone(), t.branchName(), t.cashier(), t.clientName(), t.clientNit(), t.clientEmail(), lineas,
                t.subtotal(), t.discountTotal(), t.taxableBase(), t.tax(), t.taxRate(), t.total(), t.paymentMethod(), t.credit(), t.fel(),
                t.status(), null, null, t.payments(), null, null, null, null);
    }

    @Test
    void elColorDeLaEmpresaMandaSiLoTieneYSiempreSeLee() {
        InvoiceStyle suyo = new InvoiceStyle("letter", "band", new InvoiceOptions("#1d6b57", true, false, false, true, true, true, false, false, null, null));
        assertEquals("#112233", new InvoiceLook(suyo, null, "#112233", null).color());
        assertEquals("#1d6b57", new InvoiceLook(suyo, null, null, null).color(), "sin color de marca, el del diseño");
        assertEquals("#1d6b57", new InvoiceLook(suyo, null, "url(x)", null).color(), "uno mal escrito no llega al papel");

        assertEquals("#ffffff", InvoiceColor.sobre("#1d6b57"));
        assertEquals("#1c1c1c", InvoiceColor.sobre("#ffe066"), "sobre un amarillo, letra oscura");
        assertEquals("#1d6b57", InvoiceColor.enPapel("#1d6b57"));
        assertEquals("#1c1c1c", InvoiceColor.enPapel("#ffe066"), "un amarillo sobre blanco no se lee");
    }

    @Test
    void elTextoAlPieSaleComoSeEscribio() {
        for (String papel : InvoiceStyle.BASES.keySet()) {
            InvoiceLook look = new InvoiceLook(new InvoiceStyle(papel, "classic", NADA), null, null, "Cambios en 8 días\n<b>Vuelva pronto</b>");
            String html = InvoiceDocument.html(InvoiceSamples.ticket(InvoiceSamples.NORMAL), look, null);
            assertTrue(html.contains("Cambios en 8 días<br/>&lt;b&gt;Vuelva pronto&lt;/b&gt;"), papel);
            assertFalse(html.contains("GRACIAS POR SU COMPRA"), papel);
        }
    }
}
