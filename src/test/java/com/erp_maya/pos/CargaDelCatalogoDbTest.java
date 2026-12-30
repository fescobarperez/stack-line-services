package com.erp_maya.pos;

import com.erp_maya.accounting.service.InventoryCheckService;
import com.erp_maya.catalog.dto.ProductLoadDtos;
import com.erp_maya.catalog.dto.ProductLoadDtos.Load;
import com.erp_maya.catalog.dto.ProductLoadDtos.RowRequest;
import com.erp_maya.catalog.dto.ProductResponse;
import com.erp_maya.catalog.dto.ProductSummary;
import com.erp_maya.catalog.service.ProductLoadService;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.repository.StockMovementRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La carga del catálogo de principio a fin. Cómo correrla: {@link CajaRapidaDbTest}. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class CargaDelCatalogoDbTest extends CajaConBase {

    private static final List<String> CAMPOS = List.of("sku", "name", "category", "unit", "price", "cost", "stock", "barcodes", "sellStep",
            "brand", "minStock", "unit1", "unit1Factor", "unit1Price", "unit1Barcodes");

    /** 15,000 filas, cortada a la mitad: termina, cuadra y repetirla no hace nada. */
    @Test
    void quince_mil_filas_se_retoman_cuadran_y_no_se_duplican() throws SQLException {
        String marca = "G" + SERIE.incrementAndGet() + "-";
        List<RowRequest> filas = new ArrayList<>();
        BigDecimal esperado = BigDecimal.ZERO;
        for (int i = 1; i <= 15_000; i++) {
            BigDecimal costo = new BigDecimal(i % 97).movePointLeft(2).add(BigDecimal.ONE);
            int hay = i % 50;
            esperado = esperado.add(costo.multiply(new BigDecimal(hay)));
            filas.add(fila(i + 1, marca + i, "Tornillo hexagonal " + i, "Grupo " + i % 40, "Unidad", costo.multiply(new BigDecimal("1.5")).toPlainString(),
                    costo.toPlainString(), String.valueOf(hay), marca + "B" + i, "", "Truper", "5", i % 10 == 0 ? "Caja" : "", i % 10 == 0 ? "100" : ""));
        }
        BigDecimal antes = resumen().valueAvg();
        long t0 = System.nanoTime();
        Load r = revisar("quince mil.xlsx", central, filas);
        long revisar = ms(t0);
        assertEquals(List.of(15_000, 15_000, 0, 0, 0), List.of(r.rows(), r.creates(), r.updates(), r.same(), r.errors()));
        assertEquals(40, r.newCategories().size());
        assertEquals("review", r.status());
        assertEquals(esperado.setScale(2, RoundingMode.HALF_UP), r.openingValue());
        assertEquals(0L, cuantos("SELECT count(*) FROM products WHERE company_id = ? AND sku LIKE '" + marca + "%'"), "revisar no guarda nada");

        // Se corta después de dos bloques: nada de existencias todavía, y se ve cuánto falta.
        guardar(r.id());
        assertEquals(2_000, guardar(r.id()).saved());
        assertEquals("saving", en(() -> ctx.getBean(ProductLoadService.class).get(r.id())).status());
        assertEquals(0L, cuantos("SELECT count(*) FROM stock_movements WHERE company_id = ? AND ref_type = 'product_load' AND ref_id = 'Carga " + r.id() + "'"));

        long t1 = System.nanoTime();
        Load fin = terminar(r.id());
        System.out.println("15,000 filas: revisar " + revisar + " ms, guardar 13,000 y la existencia " + ms(t1) + " ms");
        assertEquals(15_000, fin.saved());
        assertEquals(15_000 - 300, fin.openingProducts());
        assertEquals(esperado.setScale(2, RoundingMode.HALF_UP), fin.openingValue());
        assertNotNull(fin.finishedAt());

        // Una sola partida, igual a lo que subió el valor del inventario y a lo que suma el kárdex.
        assertEquals(1L, cuantos("SELECT count(*) FROM journal_entries WHERE company_id = ? AND source_type = 'product_load' AND source_id = " + r.id()));
        assertEquals(esperado.setScale(2, RoundingMode.HALF_UP), numero("SELECT total_debit FROM journal_entries WHERE company_id = ? AND source_type = 'product_load' AND source_id = " + r.id()));
        igual(esperado.toPlainString(), resumen().valueAvg().subtract(antes));
        igual("0", en(() -> ctx.getBean(InventoryCheckService.class).check(null)).difference());

        // Se encuentra por todo lo que trae, y su caja también.
        assertEquals(marca + "10", buscar(marca + "B10").get(0).sku());
        assertEquals("Caja", buscar(marca + "10").get(0).saleUnits().get(0).name());

        // El mismo archivo otra vez: todo está igual.
        Load otra = revisar("quince mil.xlsx", central, filas);
        assertEquals(List.of(0, 0, 15_000, 0), List.of(otra.creates(), otra.updates(), otra.same(), otra.errors()));
        assertEquals(14_700, otra.stockSkipped());
        igual("0", otra.openingValue());
        assertEquals("done", guardar(otra.id()).status());
        assertEquals("done", guardar(r.id()).status(), "y seguir una terminada no la repite");
        assertEquals(15_000L, cuantos("SELECT count(*) FROM products WHERE company_id = ? AND sku LIKE '" + marca + "%'"));
        assertEquals(14_700L, cuantos("SELECT count(*) FROM stock_movements WHERE company_id = ? AND ref_type = 'product_load' AND ref_id LIKE 'Carga %' "
                + "AND product_id IN (SELECT id FROM products WHERE sku LIKE '" + marca + "%')"));
    }

    @Test
    void actualiza_solo_lo_escrito() {
        Long plomeria = categoria("Plomería " + SERIE.incrementAndGet(), null);
        String codigo = "75" + SERIE.incrementAndGet();
        Long id = producto("CAR-" + SERIE.incrementAndGet(), "Codo PVC", plomeria, "5", "1", "Tubovinil", List.of(codigo));
        ajustar(id, central, "8");
        String sku = ficha(id).sku();

        Load l = cargar(central, fila(2, sku.toLowerCase(), "", "", "", "6.25", "", "50", codigo + "9", "", "", "", "Bolsa", "25", "", codigo + "8"));
        assertEquals(List.of(1, 0, 1), List.of(l.updates(), l.openingProducts(), l.stockSkipped()));
        ProductResponse p = ficha(id);
        assertEquals("Codo PVC", p.name());
        assertEquals("Tubovinil", p.brand());
        assertEquals(plomeria, p.categoryId());
        igual("6.25", p.price());
        igual("1", p.cost());
        assertEquals("Para agua potable", p.description());
        assertEquals(List.of(codigo, codigo + "9"), p.barcodes());
        assertEquals(List.of(codigo + "8"), p.saleUnits().get(0).barcodes());
        igual("8", existencia(id));
        ProductLoadDtos.Row fila = en(() -> ctx.getBean(ProductLoadService.class).rows(l.id(), "note", 0, 25)).getContent().get(0);
        assertEquals("Ya tiene movimientos en Central: su existencia no cambia", fila.note());
        assertEquals("50", fila.cells().get("stock"));

        // En la otra sucursal no se ha movido: ahí sí entra, al costo que ya lleva.
        Load otra = cargar(zona4, fila(2, sku, "", "", "", "", "", "3"));
        assertEquals(1, otra.openingProducts());
        igual("11", existencia(id));
        // Su unidad se corrige sin escribir otra vez cuánto trae.
        cargar(central, fila(2, sku, "", "", "", "", "", "", "", "", "", "", "bolsa", "", "140"));
        assertEquals(1, ficha(id).saleUnits().size());
        igual("25", ficha(id).saleUnits().get(0).factor());
        igual("140", ficha(id).saleUnits().get(0).price());
    }

    /** La primera compra promedia con lo que ya había, no le pone su costo a todo. */
    @Test
    void la_existencia_inicial_fija_su_costo_promedio() {
        String sku = "PRO-" + SERIE.incrementAndGet();
        cargar(central, fila(2, sku, "Cemento", "", "Saco", "90", "70", "100"));
        ProductResponse p = porSku(sku);
        igual("70", p.avgCost());
        List<StockMovement> kardex = en(() -> ctx.getBean(StockMovementRepository.class)
                .findByCompanyIdAndProductIdOrderByCreatedAtDescAndIdDesc(empresa, p.id(), io.micronaut.data.model.Pageable.from(0, 5))).getContent();
        assertEquals(1, kardex.size());
        assertEquals("adjustment", kardex.get(0).getMovementType());
        igual("70", kardex.get(0).getUnitCost());
    }

    /** Lo que cambió entre la revisión y guardar se vuelve a mirar: ni se pisa ni se pierde. */
    @Test
    void entre_revisar_y_guardar_pudo_pasar_algo() {
        String codigo = "76" + SERIE.incrementAndGet();
        String a = "ENT-A" + SERIE.incrementAndGet();
        String b = "ENT-B" + SERIE.incrementAndGet();
        String c = "ENT-C" + SERIE.incrementAndGet();
        Long ya = producto(c, "Ya estaba", null, "4", "1", null, null);
        Load r = revisar("x.csv", central, List.of(fila(2, a, "Uno", "", "", "1", "1", "5", codigo), fila(3, b, "Dos", "", "", "1", "1", "5"),
                fila(4, c, "", "", "", "9", "2", "5")));
        assertEquals(List.of(2, 1, 0), List.of(r.creates(), r.updates(), r.errors()));

        producto(null, "Se adelantó", null, "1", "1", null, List.of(codigo));
        Long creado = producto(b, "Dos, a mano", null, "3", "1", null, null);
        ajustar(ya, central, "2");
        Load fin = terminar(r.id());
        assertEquals(List.of(0, 2, 1, 1), List.of(fin.creates(), fin.updates(), fin.errors(), fin.openingProducts()));
        assertEquals("El código de barras " + codigo + " ya es de Se adelantó",
                en(() -> ctx.getBean(ProductLoadService.class).rows(r.id(), "error", 0, 25)).getContent().get(0).message());
        assertEquals("Dos", ficha(creado).name());
        igual("5", existencia(creado));
        igual("2", existencia(ya));
        igual("9", ficha(ya).price());
    }

    @Test
    void sin_guardar_se_descarta_y_a_medias_no() {
        Load r = revisar("x.csv", central, List.of(fila(2, "DES-" + SERIE.incrementAndGet(), "Uno", "", "", "1", "1", "5")));
        en(() -> {
            ctx.getBean(ProductLoadService.class).discard(r.id());
            return null;
        });
        assertThrows(com.erp_maya.common.ResourceNotFoundException.class, () -> en(() -> ctx.getBean(ProductLoadService.class).get(r.id())));

        Load hecha = cargar(central, fila(2, "DES-" + SERIE.incrementAndGet(), "Dos", "", "", "1", "1", ""));
        assertEquals("Esta carga ya empezó a guardarse: no se puede descartar", assertThrows(IllegalStateException.class, () -> en(() -> {
            ctx.getBean(ProductLoadService.class).discard(hecha.id());
            return null;
        })).getMessage());
        assertTrue(en(() -> ctx.getBean(ProductLoadService.class).list()).stream().anyMatch(l -> l.id().equals(hecha.id())));
        // Sin existencias no hay partida que hacer.
        assertEquals(0L, cuantosSinFalla("SELECT count(*) FROM journal_entries WHERE company_id = ? AND source_type = 'product_load' AND source_id = " + hecha.id()));
    }

    @Test
    void con_el_mes_cerrado_lo_dice_antes_de_guardar_el_primero() throws SQLException {
        Load r = revisar("x.csv", central, List.of(fila(2, "CER-" + SERIE.incrementAndGet(), "Uno", "", "", "1", "1", "5")));
        long plantilla = numero("SELECT id FROM posting_rules WHERE company_id = ? AND use_case = 'inventario.inicial'").longValue();
        cambiar("UPDATE posting_rules SET active = FALSE WHERE id = " + plantilla);
        try {
            assertTrue(assertThrows(IllegalStateException.class, () -> guardar(r.id())).getMessage().startsWith("No hay plantilla de partida asociada"));
            assertEquals("review", en(() -> ctx.getBean(ProductLoadService.class).get(r.id())).status());
        } finally {
            cambiar("UPDATE posting_rules SET active = TRUE WHERE id = " + plantilla);
        }
        assertEquals("done", terminar(r.id()).status());
        assertNull(en(() -> ctx.getBean(ProductLoadService.class).get(r.id())).userName());
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static RowRequest fila(int numero, String... valores) {
        return new RowRequest(numero, Arrays.asList(valores));
    }

    private static Load revisar(String archivo, long sucursal, List<RowRequest> filas) {
        return en(() -> ctx.getBean(ProductLoadService.class).review(new ProductLoadDtos.Request(archivo, sucursal, CAMPOS, filas), null));
    }

    private static Load guardar(Long id) {
        return en(() -> ctx.getBean(ProductLoadService.class).save(id, null));
    }

    private static Load terminar(Long id) {
        AtomicInteger vueltas = new AtomicInteger();
        Load l = guardar(id);
        while (!"done".equals(l.status()) && vueltas.incrementAndGet() < 40) l = guardar(id);
        assertEquals("done", l.status());
        return l;
    }

    private static Load cargar(long sucursal, RowRequest... filas) {
        Load r = revisar("carga.csv", sucursal, List.of(filas));
        assertEquals(0, r.errors(), () -> en(() -> ctx.getBean(ProductLoadService.class).rows(r.id(), "error", 0, 25)).getContent().toString());
        return terminar(r.id());
    }

    private static ProductResponse ficha(Long id) {
        return en(() -> ctx.getBean(ProductService.class).get(id));
    }

    private static ProductResponse porSku(String sku) {
        return ficha(buscar(sku).get(0).id());
    }

    private static ProductSummary resumen() {
        return en(() -> ctx.getBean(ProductService.class).summary(null, null, null, null));
    }

    private static long ms(long desde) {
        return (System.nanoTime() - desde) / 1_000_000;
    }

    private static long cuantos(String sql) throws SQLException {
        return nuevo(sql, empresa);
    }

    private static long cuantosSinFalla(String sql) {
        try {
            return cuantos(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static BigDecimal numero(String sql) throws SQLException {
        try (var c = java.sql.DriverManager.getConnection(URL, "erp_maya", CLAVE); var ps = c.prepareStatement(sql)) {
            ps.setObject(1, empresa);
            var r = ps.executeQuery();
            r.next();
            return r.getBigDecimal(1);
        }
    }

    private static void cambiar(String sql) throws SQLException {
        try (var c = java.sql.DriverManager.getConnection(URL, "erp_maya", CLAVE); var s = c.createStatement()) {
            s.executeUpdate(sql);
        }
    }

    private static void igual(String esperado, BigDecimal v) {
        assertEquals(0, new BigDecimal(esperado).compareTo(v), "se esperaba " + esperado + " y dio " + v);
    }
}
