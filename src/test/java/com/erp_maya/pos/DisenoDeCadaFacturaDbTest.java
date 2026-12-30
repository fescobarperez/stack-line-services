package com.erp_maya.pos;

import com.erp_maya.invoice.InvoiceOptions;
import com.erp_maya.invoice.InvoiceStyle;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.Area;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.Design;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.Preview;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.SaveRequest;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.View;
import com.erp_maya.invoice.service.CompanyInvoiceDesignService;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.DesignIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.EnableIn;
import com.erp_maya.platform.service.PlatformInvoiceDesignService;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.domain.SaleOrigin;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.SaleService;
import com.erp_maya.pos.service.SaleTicketService;
import com.erp_maya.returns.dto.CreditNoteDtos;
import com.erp_maya.returns.service.CreditNoteService;
import com.erp_maya.settings.dto.CompanySettingDtos;
import com.erp_maya.settings.service.CompanySettingService;
import com.sun.net.httpserver.HttpServer;
import io.micronaut.json.JsonMapper;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cada factura conserva el diseño y los datos con que se emitió. Cómo correrla: {@link CajaRapidaDbTest}. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class DisenoDeCadaFacturaDbTest extends CajaConBase {

    private static final String GRACIAS = "¡GRACIAS POR SU COMPRA!";
    private static HttpServer imagenes;
    private static final Map<String, byte[]> ARCHIVOS = new ConcurrentHashMap<>();
    private static final AtomicInteger DESCARGAS = new AtomicInteger();

    private Long martillo;

    @BeforeAll
    static void conSalud() throws SQLException {
        ctx.getBean(SubscriptionService.class).modules(empresa);   // La primera vez le asigna su plan.
        modulos("enabled_modules = '[\"salud\"]'");
    }

    private static void modulos(String cambio) throws SQLException {
        sql("UPDATE company_subscriptions SET " + cambio + " WHERE company_id = " + empresa);
        ctx.getBean(SubscriptionService.class).invalidate(empresa);
    }

    @BeforeAll
    static void servirLogos() throws IOException {
        imagenes = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        imagenes.createContext("/", x -> {
            DESCARGAS.incrementAndGet();
            byte[] b = ARCHIVOS.get(x.getRequestURI().getPath());
            x.sendResponseHeaders(b == null ? 404 : 200, b == null ? -1 : b.length);
            if (b != null) x.getResponseBody().write(b);
            x.close();
        });
        imagenes.start();
    }

    @AfterAll
    static void apagarLogos() { imagenes.stop(0); }

    @BeforeEach
    void desdeCero() throws SQLException {
        en(() -> disenos().save(List.of(new Area("pos", null, null), new Area("proyectos", null, null), new Area("salud", null, null)), "Ana"));
        ajuste("company.logo_url", "");
        sql("UPDATE branches SET name = 'Central', address = '1a calle' WHERE id = " + central);
        sql("UPDATE companies SET name = 'Ferretería de prueba' WHERE id = " + empresa);
        martillo = producto(null, "Martillo", null, "100", null, null, List.of());
    }

    // ── La regla ─────────────────────────────────────────────────────────

    @Test
    void cambiarElDisenoSoloTocaLasNuevas() throws Exception {
        Long franja = habilitado("letter", "band", false);
        elegir("pos", franja, "Cambios en 8 días");
        Long vieja = vender("FACT", martillo, "1", "100").id();
        SaleDtos.Document antes = documento(vieja);
        assertEquals("letter", antes.paper());
        assertTrue(antes.html().contains("Cambios en 8 días") && !antes.html().contains(GRACIAS));
        String pdf = pdf(vieja);

        // Todo lo que puede cambiar después: el diseño publicado, el elegido, el texto y que la consola se lo quite.
        PlatformInvoiceDesignService consola = ctx.getBean(PlatformInvoiceDesignService.class);
        consola.update(franja, new DesignIn("Otra " + SERIE.incrementAndGet(), null, estilo("half_letter", "modern", false)), "Beto");
        consola.publish(franja, "Beto");
        assertEquals("half_letter", documento(vender("FACT", martillo, "1", "100").id()).paper(), "la nueva sale con lo recién publicado");
        elegir("pos", franja, "Otro texto");
        consola.enable(empresa, franja, new EnableIn(false, true), "Beto");
        SaleDtos.Document nueva = documento(vender("FACT", martillo, "1", "100").id());
        assertEquals("roll_80", nueva.paper());
        assertTrue(nueva.html().contains("Otro texto"), "al volver al estándar conserva su texto");

        assertEquals(antes.html(), documento(vieja).html());
        assertEquals(pdf, pdf(vieja));
    }

    @Test
    void mudarseOCambiarNombresTampocoLasToca() throws SQLException {
        Long vieja = vender("FACT", martillo, "1", "100").id();
        String antes = documento(vieja).html();
        assertTrue(antes.contains("Ferretería de prueba") && antes.contains("1a calle") && antes.contains("Martillo"));
        sql("UPDATE branches SET name = 'Matriz', address = '9a avenida' WHERE id = " + central);
        sql("UPDATE companies SET name = 'Otro nombre' WHERE id = " + empresa);
        sql("UPDATE products SET name = 'Martillo de uña', sku = 'NUEVO-" + martillo + "' WHERE id = " + martillo);

        assertEquals(antes, documento(vieja).html());
        String nota = documento(notaDeCredito(vieja)).html();
        assertTrue(nota.contains("Matriz") && nota.contains("9a avenida"), "la nota es un documento nuevo");
        assertTrue(nota.contains("Martillo") && !nota.contains("Martillo de uña"), "pero devuelve lo que dice la factura");
        String nueva = documento(vender("FACT", martillo, "1", "100").id()).html();
        assertTrue(nueva.contains("Otro nombre") && nueva.contains("Martillo de uña"));
    }

    @Test
    void cadaAreaConElSuyoYLaNotaConElDeSuFactura() throws SQLException {
        elegir("pos", null, "De la caja");
        elegir("proyectos", habilitado("letter", "classic", false), "De la obra");
        elegir("salud", habilitado("half_letter", "modern", false), "De la clínica");
        long cliente = nuevo("INSERT INTO clients (company_id, name) VALUES (?, 'Constructora') RETURNING id", empresa);
        long obra = nuevo("INSERT INTO projects (company_id, code, name, client_id) VALUES (?, ?, 'Techo', ?) RETURNING id",
                empresa, "PRY-" + SERIE.incrementAndGet(), cliente);
        Long caja = vender("FACT", martillo, "1", "100").id();
        Long proyecto = en(() -> ctx.getBean(SaleService.class).create(servicio(obra), null)).id();
        Long clinica = en(() -> ctx.getBean(SaleService.class).createInterna(servicio(null), SaleOrigin.SALUD)).id();

        assertEquals("roll_80", documento(caja).paper());
        assertEquals("letter", documento(proyecto).paper());
        assertEquals("half_letter", documento(clinica).paper());
        assertTrue(documento(clinica).html().contains("De la clínica"));
        assertEquals("half_letter", documento(notaDeCredito(clinica)).paper());
        assertFalse(documento(notaDeCredito(proyecto)).html().contains("De la obra"), "una nota no agradece la compra");
    }

    @Test
    void lasQueSalenIgualCompartenLaMisma() throws SQLException {
        elegir("pos", null, "Texto " + SERIE.incrementAndGet());
        Long a = look(vender("FACT", martillo, "1", "100").id());
        assertEquals(a, look(vender("FACT", martillo, "2", "100").id()));
        sql("UPDATE branches SET address = '2a calle' WHERE id = " + central);
        assertNotEquals(a, look(vender("FACT", martillo, "1", "100").id()));
    }

    // ── El logo ──────────────────────────────────────────────────────────

    @Test
    void elLogoSeGuardaAntesDeVenderYCadaFacturaConservaElSuyo() throws Exception {
        elegir("pos", habilitado("letter", "classic", true), null);
        ARCHIVOS.put("/uno.png", png(1200, 300));
        ARCHIVOS.put("/dos.png", png(90, 90));
        assertFalse(documento(vender("FACT", martillo, "1", "100").id()).html().contains("<img"), "sin logo sale sin él");

        ajuste("company.logo_url", logo("/uno.png"));
        esperarLogo("/uno.png");
        Long vieja = vender("FACT", martillo, "1", "100").id();
        String antes = documento(vieja).html();
        assertTrue(antes.contains("<img src=\"data:image/png;base64,") && antes.contains("width: 180px; height: 45px"), "sin deformarlo");
        assertTrue(antes.length() < 100_000, "se guarda al tamaño del papel: " + antes.length());

        ajuste("company.logo_url", logo("/dos.png"));
        esperarLogo("/dos.png");
        int bajadas = DESCARGAS.get();
        assertTrue(documento(vender("FACT", martillo, "1", "100").id()).html().contains("width: 70px; height: 70px"));
        assertEquals(antes, documento(vieja).html());
        assertEquals(bajadas, DESCARGAS.get(), "vender e imprimir no salen a internet");
    }

    @Test
    void unLogoQueNoSeLeeODaErrorNoDetieneLaVenta() throws Exception {
        Long conLogo = habilitado("letter", "classic", true);
        elegir("pos", conLogo, null);
        assertEquals("missing", vista(conLogo, null).logo());
        ARCHIVOS.put("/logo.svg", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes());
        ajuste("company.logo_url", logo("/logo.svg"));
        esperarLogo("/logo.svg");
        assertEquals("unreadable", vista(conLogo, null).logo());
        int bajadas = DESCARGAS.get();
        assertFalse(documento(vender("FACT", martillo, "1", "100").id()).html().contains("<img"));

        assertEquals(bajadas, DESCARGAS.get(), "ya se sabe que no se lee");
        ajuste("company.logo_url", logo("/no-esta.png"));
        assertEquals("unavailable", vista(conLogo, null).logo());
        assertEquals("letter", documento(vender("FACT", martillo, "1", "100").id()).paper());
    }

    // ── Lo que elige la empresa ──────────────────────────────────────────

    @Test
    void soloEligeEntreLosSuyosYEnLasAreasDeSuPlan() throws SQLException, IOException {
        Long suyo = habilitado("letter", "band", true);
        Long ajeno = publicado("letter", "classic", false);
        View v = en(() -> disenos().get());
        assertEquals(List.of("pos", "salud", "proyectos"), v.areas().stream().map(Area::area).toList());
        Design estandar = v.designs().getFirst();
        assertTrue(estandar.standard() && !estandar.logo(), "el estándar va primero");
        assertTrue(v.designs().stream().anyMatch(d -> d.id().equals(suyo) && d.logo() && "letter".equals(d.paper())));
        assertFalse(v.designs().stream().anyMatch(d -> d.id().equals(ajeno)));
        assertThrows(IllegalStateException.class, () -> elegir("pos", ajeno, null));
        assertThrows(IllegalStateException.class, () -> vista(ajeno, null));

        assertNull(elegir("pos", estandar.id(), "  Línea 1\r\nLínea 2\u0007  ").designId(), "el estándar se guarda como nulo");
        assertEquals("Línea 1\nLínea 2", area("pos").footer());
        assertNull(elegir("pos", suyo, " \n ").footer());
        assertThrows(IllegalStateException.class, () -> elegir("pos", suyo, "x".repeat(401)));
        assertThrows(IllegalStateException.class, () -> elegir("bodega", suyo, null));

        modulos("enabled_modules = '[]'");
        try {
            assertEquals(List.of("pos", "proyectos"), en(() -> disenos().get()).areas().stream().map(Area::area).toList());
            assertThrows(IllegalStateException.class, () -> elegir("salud", null, null));
        } finally {
            modulos("enabled_modules = '[\"salud\"]'");
        }
        JsonMapper json = ctx.getBean(JsonMapper.class);
        assertEquals(new Area("pos", null, null), json.readValue("{\"areas\":[{\"area\":\"pos\"}]}", SaveRequest.class).areas().getFirst());
        assertTrue(json.writeValueAsString(en(() -> disenos().get())).contains("{\"area\":\"salud\",\"designId\":null,\"footer\":null}"));
    }

    @Test
    void laMuestraLlevaLosDatosDeLaEmpresaYNoGuardaNada() {
        Long suyo = habilitado("half_letter", "band", false);
        Preview p = vista(suyo, "Hola <b>");
        assertEquals("half_letter", p.paper());
        assertNull(p.logo(), "este diseño no lo lleva");
        for (String dato : List.of("Ferretería de prueba", "1a calle", "Hola &lt;b&gt;", "DOCUMENTO DE PRUEBA, SIN VALIDEZ FISCAL")) {
            assertTrue(p.html().contains(dato), dato);
        }
        assertEquals(new Area("pos", null, null), area("pos"));
        assertEquals("roll_80", vista(null, null).paper());
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static CompanyInvoiceDesignService disenos() { return ctx.getBean(CompanyInvoiceDesignService.class); }

    private static InvoiceStyle estilo(String papel, String base, boolean logo) {
        return new InvoiceStyle(papel, base, new InvoiceOptions("#1d6b57", false, logo, true, true, true, true, false, false, null, null));
    }

    private static Long publicado(String papel, String base, boolean logo) {
        PlatformInvoiceDesignService consola = ctx.getBean(PlatformInvoiceDesignService.class);
        return consola.publish(consola.create(new DesignIn("Diseño " + SERIE.incrementAndGet(), null, estilo(papel, base, logo)), "Beto").id(), "Beto").id();
    }

    private static Long habilitado(String papel, String base, boolean logo) {
        Long id = publicado(papel, base, logo);
        ctx.getBean(PlatformInvoiceDesignService.class).enable(empresa, id, new EnableIn(true, null), "Beto");
        return id;
    }

    private static Area elegir(String area, Long diseno, String pie) {
        return en(() -> disenos().save(List.of(new Area(area, diseno, pie)), "Ana")).areas().stream()
                .filter(a -> a.area().equals(area)).findFirst().orElseThrow();
    }

    private static Area area(String cual) {
        return en(() -> disenos().get()).areas().stream().filter(a -> a.area().equals(cual)).findFirst().orElseThrow();
    }

    private static Preview vista(Long diseno, String pie) { return en(() -> disenos().preview(diseno, pie)); }

    private static SaleDtos.Document documento(Long venta) {
        SaleTicketService t = ctx.getBean(SaleTicketService.class);
        return en(() -> t.documento(t.ticket(venta), null));
    }

    private static String pdf(Long venta) throws IOException {
        SaleTicketService t = ctx.getBean(SaleTicketService.class);
        try (PDDocument d = Loader.loadPDF(en(() -> t.pdf(t.ticket(venta))))) {
            return d.getPage(0).getMediaBox() + new PDFTextStripper().getText(d);
        }
    }

    private static SaleDtos.Request servicio(Long proyecto) {
        return new SaleDtos.Request(null, "FACT", null, null, null, null, central, null, turno, "efectivo", "paid", false, null, null, proyecto,
                List.of(new SaleDtos.ItemRequest(null, "Servicio", BigDecimal.ONE, new BigDecimal("100"), null, null, null)));
    }

    private static Long notaDeCredito(Long factura) {
        return en(() -> {
            CreditNoteService notas = ctx.getBean(CreditNoteService.class);
            Long renglon = notas.returnable(factura, null).lines().getFirst().saleItemId();
            return notas.create(new CreditNoteDtos.Request(factura, "devolucion", "Salió defectuoso", "efectivo", turno,
                    List.of(new CreditNoteDtos.ItemRequest(renglon, BigDecimal.ONE)), null), null);
        }).documentId();
    }

    private static Long look(Long venta) throws SQLException {
        return nuevo("SELECT invoice_look_id FROM sales WHERE id = ?", venta);
    }

    private static void ajuste(String clave, String valor) {
        en(() -> ctx.getBean(CompanySettingService.class).put(clave, new CompanySettingDtos.Request(valor, "company")));
    }

    private static String logo(String archivo) { return "http://127.0.0.1:" + imagenes.getAddress().getPort() + archivo; }

    /** Se baja en segundo plano al guardar la configuración. */
    private static void esperarLogo(String archivo) throws Exception {
        for (int i = 0; i < 100; i++) {
            if (nuevo("SELECT count(*) FROM company_invoice_logos WHERE company_id = ? AND source_url = ?", empresa, logo(archivo)) == 1) return;
            Thread.sleep(50);
        }
        throw new AssertionError("no se guardó " + archivo);
    }

    private static byte[] png(int ancho, int alto) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_RGB), "png", b);
        return b.toByteArray();
    }

    private static void sql(String que) throws SQLException {
        try (Connection c = conexion(); Statement st = c.createStatement()) { st.execute(que); }
    }
}
