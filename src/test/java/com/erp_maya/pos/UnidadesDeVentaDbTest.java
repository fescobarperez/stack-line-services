package com.erp_maya.pos;

import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.dto.ProductRequest.SaleUnit;
import com.erp_maya.catalog.dto.ProductResponse;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.dashboard.repository.DashboardSaleItemRepository;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.invoice.InvoiceDocument;
import com.erp_maya.invoice.InvoiceLook;
import com.erp_maya.pos.dto.PosProductDtos;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.SaleTicketService;
import com.erp_maya.pos.service.SaleVoidService;
import com.erp_maya.returns.dto.CreditNoteDtos;
import com.erp_maya.returns.service.CreditNoteService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Clavos por libra y por quintal: la venta, la devolución, la anulación y la ficha. Cómo correrla: {@link CajaRapidaDbTest}. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class UnidadesDeVentaDbTest extends CajaConBase {

    @Test
    void un_quintal_y_quince_libras_bajan_115_y_todo_vuelve() {
        ProductResponse clavo = clavo("none", unidad(null, "Quintal", "100", "590", null, null));
        ajustar(clavo.id(), central, "500");
        SaleDtos.Response v = vender("FACT", List.of(renglon(clavo.id(), unidad(clavo, "Quintal"), "1", "590"), renglon(clavo.id(), "15", "6.50")));
        assertEquals("687.50", v.total().toPlainString());
        igual("385", existencia(clavo.id()));

        SaleDtos.Ticket ticket = en(() -> ctx.getBean(SaleTicketService.class).ticket(v.id()));
        assertEquals(List.of("Quintal", "Libra"), ticket.lines().stream().map(SaleDtos.TicketLine::unit).toList());
        String papel = InvoiceDocument.html(ticket, InvoiceLook.STANDARD, null);
        assertTrue(papel.contains("1 Quintal x Q 590.00"), papel);

        // Lo más vendido suma libras, no «1 quintal + 15 libras = 16».
        Object[] top = en(() -> ctx.getBean(DashboardSaleItemRepository.class).topProductsSince(empresa, Instant.now().minusSeconds(3600),
                io.micronaut.data.model.Pageable.from(0, 100))).stream().filter(r -> r[0].equals(clavo.id())).findFirst().orElseThrow();
        igual("115", (BigDecimal) top[3]);

        CreditNoteDtos.Returnable queda = en(() -> ctx.getBean(CreditNoteService.class).returnable(v.id(), null));
        assertEquals(List.of("Quintal", "Libra"), queda.lines().stream().map(CreditNoteDtos.ReturnableLine::unit).toList());
        CreditNoteDtos.Response nota = devolver(v.id(), queda.lines().get(0).saleItemId(), "1");
        assertEquals("590.00", nota.total().toPlainString());
        assertEquals("Quintal", nota.items().get(0).unit());
        igual("485", existencia(clavo.id()));

        anular(nota.documentId());
        igual("385", existencia(clavo.id()));
        anular(v.id());
        igual("500", existencia(clavo.id()));
    }

    /** Con lotes, los dos renglones del producto regresan cada cual a donde estaba. */
    @Test
    void con_lotes_vuelve_a_los_mismos_lotes() {
        ProductResponse clavo = clavo("lot", unidad(null, "Quintal", "100", null, null, null));
        lote(clavo.id(), "A", "60");
        lote(clavo.id(), "B", "70");
        Map<String, String> antes = lotes(clavo.id());
        SaleDtos.Response v = vender("FACT", List.of(renglon(clavo.id(), unidad(clavo, "Quintal"), "1", "650"), renglon(clavo.id(), "15", "6.50")));
        igual("15", existencia(clavo.id()));
        anular(v.id());
        assertEquals(antes, lotes(clavo.id()));

        SaleDtos.Response otra = vender("FACT", List.of(renglon(clavo.id(), unidad(clavo, "Quintal"), "1", "650"), renglon(clavo.id(), "15", "6.50")));
        en(() -> ctx.getBean(CreditNoteService.class).create(new CreditNoteDtos.Request(otra.id(), "anulacion", "Devuelve todo lo comprado",
                "efectivo", turno, null, null), null));
        assertEquals(antes, lotes(clavo.id()));
    }

    @Test
    void lo_que_no_cuadra_en_tres_decimales_regresa_completo() {
        ProductResponse perfil = clavo("none", unidad(null, "Pulgada", "0.0254", "1", null, null));
        ajustar(perfil.id(), central, "10");
        SaleDtos.Response v = vender("FACT", List.of(renglon(perfil.id(), unidad(perfil, "Pulgada"), "3", "1")));
        igual("9.924", existencia(perfil.id()));
        Long linea = v.items().get(0).id();
        for (int i = 0; i < 3; i++) devolver(v.id(), linea, "1");
        igual("10", existencia(perfil.id()));
    }

    @Test
    void cambiar_la_ficha_no_cambia_lo_vendido() {
        ProductResponse clavo = clavo("none", unidad(null, "Quintal", "100", "590", null, null), unidad(null, "Arroba", "25", null, null, null));
        ajustar(clavo.id(), central, "500");
        Long quintal = unidad(clavo, "Quintal");
        SaleDtos.Response v = vender("FACT", List.of(renglon(clavo.id(), quintal, "1", "590")));

        // Ahora trae 110 y se llama distinto; la arroba, que nadie compró, se quita.
        ProductResponse otro = guardar(clavo, unidad(quintal, "Quintal largo", "110", "600", null, null));
        assertEquals(List.of("Quintal largo"), otro.saleUnits().stream().map(ProductResponse.SaleUnit::name).toList());
        assertEquals("Quintal", en(() -> ctx.getBean(SaleTicketService.class).ticket(v.id())).lines().get(0).unit());
        devolver(v.id(), v.items().get(0).id(), "1");
        igual("500", existencia(clavo.id()));

        // Ya se vendió: quitarla la desactiva, y no se puede seguir vendiendo.
        ProductResponse sin = guardar(clavo);
        assertFalse(sin.saleUnits().get(0).active());
        assertTrue(buscar(clavo.sku()).get(0).saleUnits().isEmpty());
        assertEquals("Clavo ya no se vende por Quintal largo. Cambia la unidad del renglón o quítalo.",
                assertThrows(IllegalStateException.class, () -> vender("FACT", List.of(renglon(clavo.id(), quintal, "1", "600")))).getMessage());
        // Volver a escribirla la reactiva: es la misma.
        ProductResponse vuelve = guardar(clavo, unidad(null, "quintal LARGO", "100", null, null, null));
        assertEquals(quintal, vuelve.saleUnits().get(0).id());
        assertTrue(vuelve.saleUnits().get(0).active());
    }

    @Test
    void el_codigo_dice_que_unidad_es() {
        String pieza = "740" + SERIE.incrementAndGet();
        String caja = "741" + SERIE.incrementAndGet();
        ProductResponse p = en(() -> ctx.getBean(ProductService.class).create(ficha("TOR-" + SERIE.incrementAndGet(), "Tornillo", "Unidad", "0.50", "none",
                List.of(pieza), List.of(new SaleUnit(null, "Caja", new BigDecimal("100"), new BigDecimal("42"), null, true, List.of(caja))))));
        Long id = unidad(p, "Caja");
        assertEquals(List.of(pieza), p.barcodes());
        assertEquals(List.of(caja), p.saleUnits().get(0).barcodes());

        PosProductDtos.Product porCaja = buscar(caja).get(0);
        assertTrue(porCaja.exact());
        assertEquals(id, porCaja.scannedUnitId());
        assertEquals(0L, buscar(pieza).get(0).scannedUnitId());
        PosProductDtos.Product porSku = buscar(p.sku()).get(0);
        assertTrue(porSku.exact());
        assertNull(porSku.scannedUnitId(), "por SKU entra la que propone la caja");
        assertTrue(porSku.saleUnits().get(0).preferred());
        igual("42", porSku.saleUnits().get(0).price());

        // La pantalla anterior no conoce las unidades: guardar desde ella no las toca.
        ProductResponse igual = en(() -> ctx.getBean(ProductService.class).update(p.id(), ficha(p.sku(), "Tornillo", "Unidad", "0.60", "none",
                List.of(pieza), null)));
        assertEquals(List.of(caja), igual.saleUnits().get(0).barcodes());
        assertEquals(id, buscar(caja).get(0).scannedUnitId());

        // El código pasa de la pieza a la caja, y en las dos a la vez no puede estar.
        ProductResponse movido = en(() -> ctx.getBean(ProductService.class).update(p.id(), ficha(p.sku(), "Tornillo", "Unidad", "0.60", "none",
                List.of(caja), List.of(new SaleUnit(id, "Caja", new BigDecimal("100"), null, null, null, List.of(pieza))))));
        assertEquals(List.of(caja), movido.barcodes());
        assertEquals(id, buscar(pieza).get(0).scannedUnitId());
        igual("60", buscar(pieza).get(0).saleUnits().get(0).price());
        assertEquals("El código " + pieza + " está en dos unidades del producto; déjalo en una",
                assertThrows(IllegalStateException.class, () -> en(() -> ctx.getBean(ProductService.class).update(p.id(), ficha(p.sku(), "Tornillo",
                        "Unidad", "0.60", "none", List.of(pieza), List.of(new SaleUnit(id, "Caja", new BigDecimal("100"), null, null, null,
                                List.of(pieza))))))).getMessage());
        assertThrows(IllegalStateException.class, () -> producto(pieza, "Otro", null, "1", "1", null, null), "ni ser el SKU de otro");

        // Al quitar la caja, su código queda libre para otro producto.
        en(() -> ctx.getBean(ProductService.class).update(p.id(), ficha(p.sku(), "Tornillo", "Unidad", "0.60", "none", null, List.of())));
        producto(null, "Tuerca", null, "1", "1", null, List.of(pieza));
    }

    @Test
    void cada_unidad_se_vende_de_a_lo_suyo() {
        ProductResponse cable = en(() -> ctx.getBean(ProductService.class).create(new ProductRequest("CAB-" + SERIE.incrementAndGet(), "Cable", null,
                new BigDecimal("3"), BigDecimal.ONE, "Metro", null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, new BigDecimal("0.5"), List.of(unidad(null, "Rollo", "100", null, null, null)))));
        Long rollo = unidad(cable, "Rollo");
        assertEquals("Cable (Rollo) se vende por unidad entera",
                assertThrows(IllegalStateException.class, () -> vender("FACT", List.of(renglon(cable.id(), rollo, "0.5", "300")))).getMessage());
        vender("FACT", List.of(renglon(cable.id(), rollo, "1", "300"), renglon(cable.id(), "2.5", "3")));
        igual("-102.5", existencia(cable.id()));
        ProductResponse otro = clavo("none", unidad(null, "Quintal", "100", null, null, null));
        assertEquals("La unidad elegida no es de Clavo", assertThrows(IllegalStateException.class,
                () -> vender("FACT", List.of(renglon(otro.id(), rollo, "1", "300")))).getMessage());
    }

    /** Intercambiar los nombres de dos unidades no choca con el índice que impide repetirlos. */
    @Test
    void los_nombres_se_pueden_intercambiar() {
        ProductResponse p = clavo("none", unidad(null, "Caja", "10", null, null, null), unidad(null, "Paquete", "50", null, null, null));
        ProductResponse r = guardar(p, unidad(unidad(p, "Caja"), "Paquete", "10", null, null, null),
                unidad(unidad(p, "Paquete"), "Caja", "50", null, null, null));
        Map<String, String> trae = new TreeMap<>();
        r.saleUnits().forEach(u -> trae.put(u.name(), u.factor().stripTrailingZeros().toPlainString()));
        assertEquals(Map.of("Paquete", "10", "Caja", "50"), trae);
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static ProductResponse clavo(String lotes, SaleUnit... unidades) {
        return en(() -> ctx.getBean(ProductService.class).create(ficha("CLA-" + SERIE.incrementAndGet(), "Clavo", "Libra", "6.50", lotes, null,
                List.of(unidades))));
    }

    private static ProductResponse guardar(ProductResponse p, SaleUnit... unidades) {
        return en(() -> ctx.getBean(ProductService.class).update(p.id(), ficha(p.sku(), p.name(), p.unit(), "6.50", null, null, List.of(unidades))));
    }

    private static ProductRequest ficha(String sku, String nombre, String unidad, String precio, String lotes, List<String> codigos,
                                        List<SaleUnit> unidades) {
        return new ProductRequest(sku, nombre, null, new BigDecimal(precio), new BigDecimal("4"), unidad, null, null, null, null, null, null, null,
                null, null, null, null, null, null, lotes, null, null, null, null, codigos, BigDecimal.ONE, unidades);
    }

    private static SaleUnit unidad(Long id, String nombre, String trae, String precio, Boolean propone, List<String> codigos) {
        return new SaleUnit(id, nombre, new BigDecimal(trae), precio == null ? null : new BigDecimal(precio), null, propone, codigos);
    }

    private static Long unidad(ProductResponse p, String nombre) {
        return p.saleUnits().stream().filter(u -> u.name().equals(nombre)).findFirst().orElseThrow().id();
    }

    private static SaleDtos.ItemRequest renglon(Long producto, Long unidad, String cantidad, String precio) {
        return new SaleDtos.ItemRequest(producto, null, new BigDecimal(cantidad), new BigDecimal(precio), null, null, null, unidad);
    }

    private static CreditNoteDtos.Response devolver(Long venta, Long renglon, String cantidad) {
        return en(() -> ctx.getBean(CreditNoteService.class).create(new CreditNoteDtos.Request(venta, "devolucion", "No le sirvió",
                "efectivo", turno, List.of(new CreditNoteDtos.ItemRequest(renglon, new BigDecimal(cantidad))), null), null));
    }

    private static void anular(Long venta) {
        en(() -> ctx.getBean(SaleVoidService.class).anular(venta, "Se cobró por error", null));
    }

    private static void lote(Long producto, String codigo, String cantidad) {
        en(() -> ctx.getBean(StockService.class).adjust(new StockDtos.AdjustmentRequest(producto, central, new BigDecimal(cantidad), codigo,
                "prueba", null, null, null, null), null));
    }

    private static Map<String, String> lotes(Long producto) {
        try (Connection c = DriverManager.getConnection(URL, "erp_maya", CLAVE);
             PreparedStatement ps = c.prepareStatement("SELECT l.code, sum(s.quantity) FROM product_stock s JOIN stock_lots l ON l.id = s.lot_id "
                     + "WHERE s.product_id = ? GROUP BY l.code")) {
            ps.setLong(1, producto);
            ResultSet r = ps.executeQuery();
            Map<String, String> out = new TreeMap<>();
            while (r.next()) out.put(r.getString(1), r.getBigDecimal(2).stripTrailingZeros().toPlainString());
            return out;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void igual(String esperado, BigDecimal valor) {
        assertEquals(0, new BigDecimal(esperado).compareTo(valor), "esperado " + esperado + " y es " + valor);
    }
}
