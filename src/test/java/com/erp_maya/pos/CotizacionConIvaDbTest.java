package com.erp_maya.pos;

import com.erp_maya.mail.service.QuotePdfService;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.project.dto.ProjectDtos;
import com.erp_maya.project.dto.ProjectQuoteBuilderDtos;
import com.erp_maya.project.service.ProjectQuoteBuilderService;
import com.erp_maya.project.service.ProjectService;
import com.erp_maya.quote.dto.QuoteChargeDtos;
import com.erp_maya.quote.dto.QuoteDtos;
import com.erp_maya.quote.service.ClientPricePreviewService;
import com.erp_maya.quote.service.QuoteChargeService;
import com.erp_maya.quote.service.QuoteService;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La opción «los precios del catálogo ya incluyen IVA»: con ella, la cotización y la venta
 * dan el mismo total. Cómo correrla: {@link CajaRapidaDbTest}.
 */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class CotizacionConIvaDbTest extends CajaConBase {

    @BeforeEach
    void sinLaOpcion() throws SQLException { opcion(false); }

    @Test
    void la_cotizacion_y_la_venta_dan_el_mismo_total() throws SQLException {
        Long clavo = conExistencia("8.50"), martillo = conExistencia("65.00");
        SaleDtos.Response venta = vender("FACT", List.of(renglon(clavo, "12", "8.50"), renglon(martillo, "8", "65.00")));
        assertEquals("622.00", venta.total().toPlainString());

        // Sin la opción, como siempre: el IVA se suma.
        QuoteDtos.Response antes = cotizar(linea(clavo, "12"), linea(martillo, "8"));
        assertFalse(antes.pricesIncludeTax());
        assertEquals("622.00 + 74.64 = 696.64", montos(antes));

        opcion(true);
        QuoteDtos.Response q = cotizar(linea(clavo, "12"), linea(martillo, "8"));
        assertTrue(q.pricesIncludeTax());
        assertEquals("555.36 + 66.64 = 622.00", montos(q));
        assertEquals(venta.tax(), q.tax());
        assertEquals(List.of("8.50", "65.00"), q.items().stream().map(i -> i.unitPrice().toPlainString()).toList());

        // El cliente ve los precios del mostrador, y suman el total.
        QuoteChargeDtos.ClientPrices alCliente = en(() -> cargos().getClientPrices(q.id()));
        assertTrue(alCliente.pricesIncludeTax());
        assertEquals(List.of("102.00", "520.00"), alCliente.lines().stream().map(l -> l.lineTotal().toPlainString()).toList());
        // Y el carrito del asistente, antes de que exista la cotización, dice lo mismo.
        QuoteChargeDtos.PreviewPrices previo = en(() -> ctx.getBean(ClientPricePreviewService.class).preview(new QuoteChargeDtos.PreviewRequest(List.of(
                new QuoteChargeDtos.PreviewLine("a", n("12"), null, clavo, null, null, null),
                new QuoteChargeDtos.PreviewLine("b", n("8"), null, martillo, null, null, null)))));
        assertTrue(previo.pricesIncludeTax());
        assertEquals("622.00", previo.total().toPlainString());
        assertEquals(List.of("102.00", "520.00"), previo.lines().stream().map(l -> l.lineTotal().toPlainString()).toList());
        String pdf = pdf(q.id());
        for (String dice : List.of("Q 102.00", "Q 520.00", "Subtotal sin IVA Q 555.36", "Q 66.64", "Q 622.00")) assertTrue(pdf.contains(dice), dice + " en:\n" + pdf);
        assertTrue(pdf(antes.id()).contains("Subtotal Q 622.00"));
    }

    @Test
    void lo_que_se_le_agrega_tambien_va_con_el_IVA_dentro() throws SQLException {
        opcion(true);
        QuoteDtos.Response q = cotizar(linea(conExistencia("100.00"), "10"));
        en(() -> cargos().addCharge(q.id(), new QuoteChargeDtos.Request(null, "Flete", "fixed", n("50"), 1)));
        QuoteChargeDtos.Summary r = en(() -> cargos().setAdjustment(q.id(), n("-20")));
        assertEquals("1030.00", r.total().toPlainString());
        assertEquals("110.36", r.tax().toPlainString());
        assertEquals(r.total(), r.adjustedBase().add(r.tax()));
        assertEquals("919.64 + 110.36 = 1030.00", montos(en(() -> quotes().get(q.id()))));

        // En el proyecto, el flete es un costo sin su IVA y las columnas siguen sumando.
        en(() -> quotes().updateStatus(q.id(), new QuoteDtos.StatusRequest("aprobada", null, "Ana")));
        ProjectDtos.Response proyecto = en(() -> ctx.getBean(ProjectService.class).get(q.projectId()));
        assertEquals("44.64", proyecto.executed().setScale(2).toPlainString());
        assertEquals("1030.00", proyecto.contracted().setScale(2).toPlainString());
        ProjectDtos.QuoteRef ref = proyecto.quotes().get(0);
        assertEquals("44.64", ref.charges().get(0).computedAmount().toPlainString());
        assertEquals("937.50", ref.operatingCost().toPlainString());
        assertEquals(ref.total(), ref.subtotal().add(ref.tax()));
    }

    /** Cambiar la opción no mueve lo que ya existe; lo que se le agregue del catálogo le queda al mismo precio. */
    @Test
    void las_que_ya_existen_no_cambian() throws SQLException {
        Long clavo = conExistencia("112.00"), otro = conExistencia("56.00");
        QuoteDtos.Response vieja = cotizar(linea(clavo, "1"));
        opcion(true);
        QuoteDtos.Response hoy = en(() -> quotes().get(vieja.id()));
        assertFalse(hoy.pricesIncludeTax());
        assertEquals("112.00 + 13.44 = 125.44", montos(hoy));
        QuoteDtos.Response mas = agregar(hoy, otro);
        assertEquals("50.00", mas.items().get(1).unitPrice().toPlainString());
        assertEquals("162.00 + 19.44 = 181.44", montos(mas));

        QuoteDtos.Response nueva = cotizar(linea(clavo, "1"));
        opcion(false);
        QuoteDtos.Response sigue = en(() -> quotes().get(nueva.id()));
        assertTrue(sigue.pricesIncludeTax());
        assertEquals("112.00", sigue.total().toPlainString());
        assertEquals("62.72", agregar(sigue, otro).items().get(1).unitPrice().toPlainString());
    }

    /** Los materiales de un proyecto entran a su costo, sin IVA: el cliente paga lo mismo con la opción y sin ella. */
    @Test
    void lo_que_parte_del_costo_no_pierde_el_IVA() throws SQLException {
        opcion(true);
        Long clavo = conExistencia("10.00");
        QuoteDtos.Response q = cotizar(linea(clavo, "1"));
        var nuevas = new ProjectQuoteBuilderDtos.Request(null, LocalDate.now().plusDays(5), null, "Ana", null, null,
                List.of(new ProjectQuoteBuilderDtos.LineRequest("Repisa", null, null, null, n("100"), List.of(material(q.projectId(), clavo)))));
        en(() -> ctx.getBean(ProjectQuoteBuilderService.class).appendToDraft(q.projectId(), q.id(), nuevas));
        QuoteDtos.Response conRepisa = en(() -> quotes().get(q.id()));
        assertEquals("112.00", conRepisa.items().get(1).unitPrice().toPlainString());
        assertEquals("122.00", conRepisa.total().toPlainString());

        var otra = new ProjectQuoteBuilderDtos.Request(null, LocalDate.now().plusDays(5), null, "Ana", null, null,
                List.of(new ProjectQuoteBuilderDtos.LineRequest("Repisa", null, null, null, n("100"), List.of(material(q.projectId(), clavo)))));
        Long id = en(() -> ctx.getBean(ProjectQuoteBuilderService.class).createFromMaterials(q.projectId(), otra));
        QuoteDtos.Response sola = en(() -> quotes().get(id));
        assertFalse(sola.pricesIncludeTax());
        assertEquals("100.00 + 12.00 = 112.00", montos(sola));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static QuoteService quotes() { return ctx.getBean(QuoteService.class); }

    private static QuoteChargeService cargos() { return ctx.getBean(QuoteChargeService.class); }

    private static String pdf(Long id) {
        byte[] bytes = en(() -> ctx.getBean(QuotePdfService.class).generar(id)).orElseThrow();
        try (PDDocument doc = Loader.loadPDF(bytes)) {
            return new PDFTextStripper().getText(doc).replaceAll("\\s+", " ");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void opcion(boolean si) throws SQLException {
        nuevo("INSERT INTO company_settings (company_id, setting_key, setting_value) VALUES (?, 'quotes.prices_include_tax', ?) "
                + "ON CONFLICT (company_id, setting_key) DO UPDATE SET setting_value = excluded.setting_value RETURNING company_id",
                empresa, String.valueOf(si));
    }

    private static Long conExistencia(String precio) {
        Long id = producto(null, "Producto " + precio, null, precio, null, null, null);
        ajustar(id, central, "1000");
        return id;
    }

    private static long material(Long proyecto, Long producto) throws SQLException {
        return nuevo("INSERT INTO project_materials (company_id, project_id, product_id, quantity_planned, unit_cost_snapshot) "
                + "VALUES (?, ?, ?, 1, 100) RETURNING id", empresa, proyecto, producto);
    }

    private static QuoteDtos.ItemRequest linea(Long producto, String cantidad) {
        return new QuoteDtos.ItemRequest(producto, "Producto", null, n(cantidad), null, null, null, null);
    }

    private static QuoteDtos.Response cotizar(QuoteDtos.ItemRequest... lineas) {
        return en(() -> quotes().create(new QuoteDtos.Request(null, "client", null, null, "Cliente con IVA", null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, List.of(lineas), null, null, null, null, null)));
    }

    /** La misma cotización con un producto más, sin decirle el precio. */
    private static QuoteDtos.Response agregar(QuoteDtos.Response q, Long producto) {
        List<QuoteDtos.UpdateItemRequest> lineas = new ArrayList<>(q.items().stream().map(i -> new QuoteDtos.UpdateItemRequest(
                i.id(), "Producto", i.quantity(), i.unitPrice(), null, null, null, null, null)).toList());
        lineas.add(new QuoteDtos.UpdateItemRequest(null, "Otro", BigDecimal.ONE, null, null, producto, null, null, null));
        return en(() -> quotes().update(q.id(), new QuoteDtos.UpdateRequest(q.validUntil(), null, null, null, lineas, null, null)));
    }

    private static String montos(QuoteDtos.Response q) {
        return q.subtotal().setScale(2) + " + " + q.tax().setScale(2) + " = " + q.total().setScale(2);
    }

    private static BigDecimal n(String x) { return new BigDecimal(x); }
}
