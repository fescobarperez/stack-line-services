package com.erp_maya.export.service;

import com.erp_maya.export.dto.ExportDtos;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lo que llevan los PDF de «Exportar», sin base de datos ni servidor. */
class TablePdfServiceTest {

    private static final TablePdfService.Empresa EMPRESA = new TablePdfService.Empresa(
            "Comercial \"La Bendición\" & Hijos", "1234567-8", "Zona 10", "", "", "#8b1e3f");
    private static final ZonedDateTime AHORA = ZonedDateTime.parse("2026-12-24T09:05:00-06:00");

    private static ExportDtos.Column texto(String t) { return new ExportDtos.Column(t, false); }
    private static ExportDtos.Column numero(String t) { return new ExportDtos.Column(t, true); }

    private static ExportDtos.Block cuentas(int filas) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 1; i <= filas; i++) rows.add(List.of("1101" + String.format("%04d", i), "Cuenta <" + i + ">", "Q 1,250.00"));
        return new ExportDtos.Block("Balance de saldos", List.of(texto("Código"), texto("Cuenta"), numero("Saldo")), rows,
                List.of("", "Totales", "Q 99,999.99"), null);
    }

    private static ExportDtos.PdfRequest pedido(String lang, ExportDtos.Block... bloques) {
        return new ExportDtos.PdfRequest("Mayor general", "Solo cuentas con movimiento", lang, null,
                List.of(new ExportDtos.Filter("Período", "Diciembre 2026"), new ExportDtos.Filter("Sucursal", " ")), Arrays.asList(bloques));
    }

    private static String html(ExportDtos.PdfRequest p) { return TablePdfService.xhtml(p, EMPRESA, null, "Ana López", AHORA); }

    @Test
    void elPdfEsTextoConLosTitulosYElPieEnCadaHoja() throws Exception {
        byte[] pdf = TablePdfService.pdf(html(pedido("es", cuentas(120))));
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            int hojas = doc.getNumberOfPages();
            assertTrue(hojas > 1, "120 filas ocupan varias hojas");
            assertEquals("Mayor general", doc.getDocumentInformation().getTitle());
            for (int h = 1; h <= hojas; h++) {
                PDFTextStripper lector = new PDFTextStripper();
                lector.setStartPage(h);
                lector.setEndPage(h);
                String hoja = lector.getText(doc);
                assertTrue(hoja.contains("Balance de saldos"), "el nombre de la tabla, en la hoja " + h);
                assertTrue(hoja.contains("Código"), "los títulos, en la hoja " + h);
                assertTrue(hoja.contains("Página " + h + " de " + hojas), hoja);
                assertTrue(hoja.contains("Comercial 'La Bendición' & Hijos · Mayor general"), "el pie, con el nombre completo");
            }
            String todo = new PDFTextStripper().getText(doc);
            assertTrue(todo.contains("Cuenta <1>") && todo.contains("Cuenta <120>"));
            assertTrue(todo.contains("Totales Q 99,999.99"));
            assertTrue(todo.contains("Generado el 24/12/2026 09:05"));
            assertTrue(todo.contains("por Ana López"));
            assertTrue(todo.contains("Solo cuentas con movimiento"));
        }
    }

    @Test
    void elEncabezadoDiceEmpresaReporteFiltrosYQuienLoSaco() {
        String h = html(pedido("es", cuentas(1)));
        String enc = h.substring(h.indexOf("<table class=\"enc\">"), h.indexOf("<div class=\"bloque"));
        assertTrue(enc.contains("Comercial &quot;La Bendición&quot; &amp; Hijos"));
        assertTrue(enc.contains("NIT 1234567-8 · Zona 10"));
        assertTrue(enc.contains("data:image/png;base64,") && enc.contains("class=\"marca\">Stackline"), "la marca de Stackline");
        assertTrue(enc.contains("class=\"titulo\">Mayor general"));
        assertTrue(enc.contains("<div class=\"de\">Período</div>Diciembre 2026"));
        assertFalse(enc.contains("Sucursal"), "un filtro sin valor no ocupa lugar");
        assertTrue(enc.contains("Generado el 24/12/2026 09:05<br />por Ana López"));
    }

    @Test
    void sinFiltrosNiNotaNoQuedanHuecos() {
        String h = TablePdfService.xhtml(new ExportDtos.PdfRequest("Usuarios", null, "es", null, null, List.of(cuentas(1))), EMPRESA, null, "", AHORA);
        assertFalse(h.contains("<table class=\"filtros\">"));
        assertFalse(h.contains("<div class=\"nota\">"));
        assertTrue(h.contains("Generado el 24/12/2026 09:05</td>"), "sin nombre no se dice «por»");
    }

    @Test
    void losFiltrosPasanDeRenglonYNoSeAceptanSinLimite() {
        List<ExportDtos.Filter> cinco = new ArrayList<>();
        for (int i = 1; i <= 5; i++) cinco.add(new ExportDtos.Filter("F" + i, "v" + i));
        String h = html(new ExportDtos.PdfRequest("X", null, "es", null, cinco, List.of(cuentas(1))));
        String tabla = h.substring(h.indexOf("<table class=\"filtros\">"), h.indexOf("<div class=\"bloque"));
        assertEquals(2, tabla.split("<tr>", -1).length - 1, "de tres en tres en una hoja vertical");
        assertEquals(6, tabla.split("<td>", -1).length - 1, "el renglón corto se completa: las columnas no se corren");
        List<ExportDtos.Filter> muchos = Collections.nCopies(TablePdfService.MAX_FILTROS + 1, cinco.get(0));
        assertThrows(IllegalStateException.class, () -> TablePdfService.validar(new ExportDtos.PdfRequest("X", null, "es", null, muchos, List.of(cuentas(1)))));
    }

    @Test
    void enInglesCambianLosTextosQuePoneElErp() {
        String h = html(pedido("en", cuentas(1)));
        assertTrue(h.contains("Generated on 24/12/2026 09:05<br />by Ana López"));
        assertTrue(h.contains("\"Page \" counter(page) \" of \""));
    }

    @Test
    void lasLetrasQueLaFuenteNoTieneNoSalenComoCuadros() {
        assertEquals("-Q 5.00 &lt;b&gt; &amp; ñ", TablePdfService.texto("−Q 5.00 <b> & ñ"));
        assertEquals("Equipo a -&gt; b >= 1".replace(">=", "&gt;="), TablePdfService.texto("💻 Equipo a → b ≥ 1"));
        assertEquals("a b", TablePdfService.texto("a\u0007b"));
        assertEquals("", TablePdfService.texto(null));
        assertEquals(TablePdfService.MAX_TEXTO, TablePdfService.texto("x".repeat(5_000)).length());
    }

    @Test
    void unaTablaAnchaSeAcuestaYAchicaLaLetra() {
        assertEquals(TablePdfService.Hoja.VERTICAL, TablePdfService.Hoja.para(80));
        assertEquals(TablePdfService.Hoja.HORIZONTAL, TablePdfService.Hoja.para(140));
        assertEquals(TablePdfService.Hoja.HORIZONTAL_MINIMA, TablePdfService.Hoja.para(900));
        assertTrue(html(pedido("es", cuentas(1))).contains("size: letter;"));
    }

    @Test
    void unImportePideSuAnchoCompletoYUnTextoLargoBajaDeLinea() {
        double[] a = TablePdfService.anchos(new ExportDtos.Block(null, List.of(texto("Descripción"), numero("Q")),
                List.of(List.of("palabra ".repeat(40), "Q 12,345,678.90")), null, null));
        assertEquals(38 + 2.5, a[0]);
        assertEquals(15.35 + 2.5, a[1], 0.001);   // la Q mayúscula ocupa un poco más
    }

    @Test
    void unaFilaCortaONulaNoRompeLaTabla() {
        ExportDtos.Block b = new ExportDtos.Block("X", List.of(texto("A"), numero("B")),
                Arrays.asList(List.of("solo A"), null, Arrays.asList(null, "2")), null, Arrays.asList(0, null, 99));
        assertDoesNotThrow(() -> TablePdfService.pdf(html(pedido(null, b))));
    }

    @Test
    void rechazaLoVacioYLoDemasiadoGrande() {
        assertThrows(IllegalStateException.class, () -> TablePdfService.validar(null));
        assertThrows(IllegalStateException.class, () -> TablePdfService.validar(pedido("es", cuentas(0))));
        assertDoesNotThrow(() -> TablePdfService.validar(pedido("es", cuentas(TablePdfService.MAX_FILAS))));
        String m = assertThrows(IllegalStateException.class,
                () -> TablePdfService.validar(pedido("es", cuentas(TablePdfService.MAX_FILAS + 1)))).getMessage();
        assertTrue(m.contains("5,001 filas") && m.contains("Excel"), m);
        ExportDtos.Block ancha = new ExportDtos.Block("X", Collections.nCopies(21, texto("c")), List.of(List.of("1")), null, null);
        assertThrows(IllegalStateException.class, () -> TablePdfService.validar(pedido("es", ancha)));
    }

    @Test
    void unaPalabraCortaNoSeParteAunqueLaTablaVayaLlena() throws Exception {
        // El libro de ventas: doce columnas, y «NCRE» en la más angosta.
        List<ExportDtos.Column> columnas = List.of(numero("No."), texto("Fecha"), texto("Tipo"), texto("Serie"), texto("Número"), texto("UUID"),
                texto("NIT receptor"), texto("Receptor"), numero("Afecto"), numero("Exento"), numero("IVA"), numero("Total"));
        List<List<String>> filas = List.of(
                List.of("1", "2026-12-23", "FACT", "A", "498598", "58568d99-57dc-486e-8d14-383eefa68e68", "7654321-0", "Prueba contable - Hotel Las Flores, S.A.", "10,000.00", "0.00", "1,200.00", "11,200.00"),
                List.of("2", "2026-12-23", "NCRE", "A", "509994", "c2da0160-b74c-45fe-87b8-f48dcabecf76", "CF", "Consumidor Final", "-300.00", "0.00", "-36.00", "-336.00"),
                List.of("3", "2026-12-23", "NDEB", "A", "509983", "34deb31f-323a-4a85-a76f-c2dbc365b34c", "CF", "Consumidor Final", "100.00", "0.00", "12.00", "112.00"));
        try (PDDocument doc = Loader.loadPDF(TablePdfService.pdf(html(pedido("es", new ExportDtos.Block("Libro", columnas, filas, null, null)))))) {
            String todo = new PDFTextStripper().getText(doc);
            assertTrue(todo.contains("NCRE") && todo.contains("NDEB") && todo.contains("FACT"), todo);
        }
    }

    @Test
    void elTituloDeUnaTablaNuncaQuedaSoloAlFinalDeLaHoja() throws Exception {
        // Con cada largo de la primera tabla, la segunda empieza en otra altura de la hoja.
        for (int filas = 26; filas <= 42; filas++) {
            for (int sucursales : new int[]{1, 6, 45}) {
                ExportDtos.Block b = new ExportDtos.Block("Sucursales", List.of(texto("Sucursal"), numero("Total")),
                        Collections.nCopies(sucursales, List.of("Bodega Central", "100.00")), null, null);
                try (PDDocument doc = Loader.loadPDF(TablePdfService.pdf(html(pedido("es", cuentas(filas), b))))) {
                    for (int hoja = 1; hoja <= doc.getNumberOfPages(); hoja++) {
                        PDFTextStripper lector = new PDFTextStripper();
                        lector.setStartPage(hoja);
                        lector.setEndPage(hoja);
                        String t = lector.getText(doc);
                        assertTrue(!t.contains("Sucursales") || t.contains("Bodega Central"),
                                "título solo en la hoja " + hoja + " con " + filas + " y " + sucursales + " filas");
                    }
                }
            }
        }
    }

    @Test
    void laFirmaSoloSaleSiSePide() {
        assertFalse(html(pedido("es", cuentas(1))).contains("<div class=\"firma\">"));
        String h = html(new ExportDtos.PdfRequest("Recibo", null, "es", "Firma del empleado", null, List.of(cuentas(1))));
        assertTrue(h.contains("<div class=\"firma\">Firma del empleado</div>"));
    }

    @Test
    void elNombreDeLaTablaNoRepiteElDelDocumento() {
        ExportDtos.Block b = new ExportDtos.Block("Mayor general", List.of(texto("A")), List.of(List.of("1")), null, null);
        assertFalse(html(pedido("es", b)).contains("class=\"nombre\""));
    }

    @Test
    void losSubtotalesVanEnNegrita() {
        ExportDtos.Block b = new ExportDtos.Block("Balance", List.of(texto("Cuenta")), List.of(List.of("Caja"), List.of("Total activo"), List.of("Otra")), null, List.of(1));
        String h = html(pedido("es", b));
        assertTrue(h.contains("<tr class=\"par fuerte\"><td>Total activo</td>"));
        assertTrue(h.contains("<tr><td>Caja</td>"));
    }
}
