package com.erp_maya.pos;

import com.erp_maya.catalog.dto.CategoryRequest;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.dto.ProductResponse;
import com.erp_maya.catalog.dto.ProductSummary;
import com.erp_maya.catalog.service.CategoryService;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.pos.dto.PosProductDtos;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.PosProductService;
import com.erp_maya.pos.service.SaleService;
import com.erp_maya.pos.service.SaleTicketService;
import com.erp_maya.uom.dto.UomDtos;
import com.erp_maya.uom.service.UomService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La caja rápida contra un PostgreSQL de verdad: el buscador vive en SQL y dos
 * ventas a la vez no se pueden probar con repositorios de mentira.
 *
 * <p>Solo corre si se le da una base desechable, cuyo nombre empiece por
 * {@code prueba_}. Aplica en ella todas las migraciones, así que basta con crearla
 * vacía:
 * <pre>
 * docker exec maya-postgres createdb -U erp_maya prueba_caja
 * docker exec maya-postgres psql -U erp_maya -d prueba_caja -c "CREATE SCHEMA stackline_dev"
 * ERP_TEST_DB_URL='jdbc:postgresql://localhost:5433/prueba_caja?currentSchema=stackline_dev' \
 *   ERP_TEST_DB_PASSWORD=… ./gradlew test --tests '*CajaRapidaDbTest'
 * </pre>
 */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class CajaRapidaDbTest extends CajaConBase {

    // ── Un solo buscador ─────────────────────────────────────────────────

    @Test
    void el_mismo_producto_por_cualquiera_de_sus_datos() {
        Long plomeria = categoria("Plomería", null);
        Long tuberia = categoria("Tubería", plomeria);
        String sku = "TUB-" + SERIE.incrementAndGet();
        String codigo = "7401" + SERIE.incrementAndGet();
        Long id = producto(sku, "Tubo de PVC 1/2\" gris", tuberia, "9.50", "1", "Durman", List.of(codigo, "OTRO-" + codigo));

        for (String q : List.of(codigo, codigo.toLowerCase(), "OTRO-" + codigo, codigo.substring(codigo.length() - 6), sku, sku.substring(4),
                "tubo", "PVC tubo 1/2", "tubo durman 1/2\"", "tuberia gris", "plomeria pvc 1/2", "Durman", "agua potable")) {
            assertTrue(ids(q).contains(id), q);
        }
        assertTrue(buscar(codigo).get(0).exact(), "el código completo dice cuál es");
        assertTrue(buscar(sku.toLowerCase()).get(0).exact(), "y el SKU también");
        assertFalse(buscar("tubo durman").get(0).exact());
        assertTrue(ids("tubo stanley").isEmpty(), "tienen que estar todas las palabras");
        assertTrue(ids("100%").isEmpty(), "el signo que se escribe se busca, no es un comodín");

        // Cambia la marca, un código y el nombre de la categoría de arriba.
        en(() -> ctx.getBean(ProductService.class).update(id, ficha(sku, "Tubo de PVC 1/2\" gris", tuberia, "9.50", null, "Amanco",
                List.of("NUEVO-" + codigo))));
        en(() -> ctx.getBean(CategoryService.class).update(plomeria, new CategoryRequest("Agua y drenaje", null, null, null)));
        for (String q : List.of("tubo amanco", "NUEVO-" + codigo, "drenaje pvc")) assertTrue(ids(q).contains(id), q);
        for (String q : List.of("tubo durman", "OTRO-" + codigo, "plomeria pvc")) assertFalse(ids(q).contains(id), q);
        // También en Inventario, Compras y Cotizaciones, que usan la otra ruta.
        assertEquals(List.of(id), en(() -> ctx.getBean(ProductService.class).list("amanco pvc", io.micronaut.data.model.Pageable.from(0, 20)))
                .getContent().stream().map(ProductResponse::id).toList());
    }

    @Test
    void las_medidas_como_se_escriban() {
        String m = "m" + SERIE.incrementAndGet();
        Long regla = producto(null, "Regla 2 x 4 pino " + m, null, "30", "1", null, null);
        Long medio = producto(null, "Codo 1/2\" reforzado " + m, null, "3", "1", null, null);
        Long uno = producto(null, "Codo 1 1/2\" " + m, null, "5", "1", null, null);
        for (String q : List.of("2x4 ", "2 x 4 ", "2X4 ", "2\" x 4\" ", "pino 2×4 ")) assertEquals(List.of(regla), ids(q + m), q);
        assertEquals(List.of(medio, uno), ids("codo 1/2 " + m), "primero el de 1/2, aunque su nombre sea más largo");
        assertEquals(List.of(uno), ids("codo 1-1/2 " + m));
        assertEquals(List.of(uno), ids("codo 1 1/2 " + m));
        Long reductor = producto(null, "Reductor 3/4\" x 1/2\" " + m, null, "4", "1", null, null);
        assertEquals(List.of(reductor), ids("reductor 1/2 3/4 " + m), "dos fracciones no son una medida mixta");
    }

    @Test
    void un_codigo_es_de_un_solo_producto() {
        String codigo = "750" + SERIE.incrementAndGet();
        producto(null, "Martillo de uña", null, "85", "1", null, List.of(codigo));
        assertTrue(assertThrows(IllegalStateException.class, () -> producto(null, "Otro", null, "1", "1", null, List.of(codigo)))
                .getMessage().endsWith("ya es de Martillo de uña"));
        assertTrue(assertThrows(IllegalStateException.class, () -> producto(codigo, "Otro", null, "1", "1", null, null))
                .getMessage().endsWith("es el código de barras de Martillo de uña"));
    }

    @Test
    void sin_buscar_sale_primero_lo_mas_vendido_de_la_sucursal_y_su_existencia() {
        Long cat = categoria("Fijación " + SERIE.incrementAndGet(), null);
        Long clavo = producto(null, "Clavo", cat, "1", "1", null, null);
        Long perno = producto(null, "Perno", cat, "2", "1", null, null);
        Long tuerca = producto(null, "Tuerca", cat, "1", "1", null, null);
        ajustar(perno, central, "10");
        ajustar(perno, zona4, "7");
        vender("FACT", perno, "3", "2");
        vender("FACT", perno, "1", "2");
        vender("FACT", tuerca, "50", "1");

        List<PosProductDtos.Product> todos = en(() -> ctx.getBean(PosProductService.class)
                .list(null, cat, central, null, null, 0, 40)).getContent();
        assertEquals(List.of(perno, tuerca, clavo), todos.stream().map(PosProductDtos.Product::id).toList());
        assertEquals(0, new BigDecimal("6").compareTo(todos.get(0).stock()));
        assertEquals(0, new BigDecimal("7").compareTo(todos.get(0).stockElsewhere()));
        var pagina = en(() -> ctx.getBean(PosProductService.class).list(null, cat, central, null, null, 1, 2));
        assertEquals(List.of(clavo), pagina.getContent().stream().map(PosProductDtos.Product::id).toList());
        assertEquals(3, pagina.getTotalSize());
        assertEquals(3, en(() -> ctx.getBean(PosProductService.class).list(null, cat, central, null, null, 9, 2)).getTotalSize());
        assertEquals(List.of(perno), en(() -> ctx.getBean(PosProductService.class).list(null, null, central, null, List.of(perno), 0, 40))
                .getContent().stream().map(PosProductDtos.Product::id).toList());
    }

    /** Inventario ya no descarga el catálogo: ordena, filtra y suma el ERP. */
    @Test
    void la_lista_de_inventario_ordenada_filtrada_y_con_sus_totales() {
        Long cat = categoria("Pintura " + SERIE.incrementAndGet(), null);
        Long brocha = producto(null, "Brocha", cat, "10", "1", null, null);
        Long rodillo = producto(null, "Rodillo", cat, "25", "1", null, null);
        Long cubeta = producto(null, "Cubeta", cat, "90", "1", null, null);
        en(() -> ctx.getBean(ProductService.class).update(rodillo, new ProductRequest("ROD-" + SERIE.incrementAndGet(), "Rodillo", cat,
                new BigDecimal("25"), BigDecimal.ONE, "Unidad", null, null, null, null, new BigDecimal("5"), null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null)));
        ajustar(brocha, central, "4");
        ajustar(brocha, zona4, "2.5");
        ajustar(rodillo, central, "2");

        assertEquals(List.of(cubeta, rodillo, brocha), inventario(cat, null, "price", true));
        assertEquals(List.of(cubeta, rodillo, brocha), inventario(cat, null, "stock", false));
        assertEquals(List.of(brocha, cubeta, rodillo), inventario(cat, null, "name", false));
        assertEquals(List.of(brocha), inventario(cat, "ok", null, false));
        assertEquals(List.of(rodillo), inventario(cat, "low", null, false));
        assertEquals(List.of(cubeta), inventario(cat, "out", null, false));
        assertThrows(IllegalStateException.class, () -> inventario(cat, null, "company_id", false));

        ProductResponse b = en(() -> ctx.getBean(ProductService.class).get(brocha));
        assertEquals(0, new BigDecimal("6.5").compareTo(b.stock()));
        ProductSummary s = en(() -> ctx.getBean(ProductService.class).summary(null, null, cat, null));
        assertEquals(3, s.products());
        assertEquals(0, new BigDecimal("8.5").compareTo(s.stock()));
        assertEquals(0, new BigDecimal("115").compareTo(s.valueSale()), "6.5 × 10 + 2 × 25");
        assertEquals(1, en(() -> ctx.getBean(ProductService.class).summary("rodillo", null, cat, "low")).products());
        assertEquals(0, en(() -> ctx.getBean(ProductService.class).summary("rodillo", null, cat, "out")).products());
    }

    private static List<Long> inventario(Long categoria, String existencia, String orden, boolean desc) {
        var sort = orden == null ? io.micronaut.data.model.Sort.UNSORTED : io.micronaut.data.model.Sort.of(
                desc ? io.micronaut.data.model.Sort.Order.desc(orden) : io.micronaut.data.model.Sort.Order.asc(orden));
        return en(() -> ctx.getBean(ProductService.class).list(null, null, null, categoria, existencia,
                io.micronaut.data.model.Pageable.from(0, 20, sort))).getContent().stream().map(ProductResponse::id).toList();
    }

    // ── Cantidades ───────────────────────────────────────────────────────

    @Test
    void medio_martillo_no_doce_metros_y_medio_de_cable_si() {
        String unidad = "metro" + SERIE.incrementAndGet();
        en(() -> ctx.getBean(UomService.class).createUnit(
                new UomDtos.UnitRequest(unidad, unidad, null, "length", false, true, new BigDecimal("0.5"))));
        Long martillo = producto(null, "Martillo", null, "85", null, null, null);
        Long cable = en(() -> ctx.getBean(ProductService.class).create(new ProductRequest("CAB-" + SERIE.incrementAndGet(), "Cable THHN",
                null, new BigDecimal("3.33"), BigDecimal.ONE, unidad.toUpperCase(), null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null))).id();

        assertEquals("Martillo se vende por unidad entera",
                assertThrows(IllegalStateException.class, () -> vender("FACT", martillo, "0.5", "85")).getMessage());
        assertEquals("Cable THHN se vende de 0.5 en 0.5",
                assertThrows(IllegalStateException.class, () -> vender("FACT", cable, "12.3", "3.33")).getMessage());
        assertThrows(IllegalStateException.class, () -> vender("FACT", martillo, "-1", "85"));
        // 12.5 × 3.33 = 41.625 → 41.63; con 85 del martillo, 126.63.
        SaleDtos.Response v = vender("FACT", List.of(renglon(cable, "12.5", "3.33"), renglon(martillo, "1", "85")));
        assertEquals("126.63", v.total().toPlainString());
        assertEquals(0, new BigDecimal("-12.5").compareTo(existencia(cable)));
    }

    // ── Dos a la vez ─────────────────────────────────────────────────────

    @Test
    void la_venta_dice_quien_cobro() throws Exception {
        long ana = usuario("Ana");
        long beto = usuario("Beto");
        Long clavo = producto(null, "Clavo", null, "5", "1", null, null);
        ajustar(clavo, central, "10");

        SaleDtos.Response venta = vender(clavo, turno, beto, ana);
        assertEquals(ana, venta.userId(), "es quien tiene la sesión, no quien diga la petición");
        assertEquals("Ana", ticket(venta).cashier());

        // Las de antes no guardaban a nadie: lo dice su turno, si tenía cajero.
        assertNull(ticket(vender(clavo, turno, null, null)).cashier());
        long caja2 = nuevo("INSERT INTO cash_points (company_id, branch_id, code, name) VALUES (?, ?, 'C2', 'Caja 2') RETURNING id", empresa, central);
        long deBeto = nuevo("INSERT INTO cash_registers (company_id, branch_id, cash_point_id, user_id, business_date) VALUES (?, ?, ?, ?, ?) RETURNING id",
                empresa, central, caja2, beto, java.sql.Date.valueOf(LocalDate.now()));
        assertEquals("Beto", ticket(vender(clavo, deBeto, null, null)).cashier());
    }

    private static long usuario(String nombre) throws Exception {
        return nuevo("INSERT INTO users (company_id, name) VALUES (?, ?) RETURNING id", empresa, nombre);
    }

    private static SaleDtos.Response vender(Long producto, long turno, Long enLaPeticion, Long enLaSesion) {
        return en(() -> ctx.getBean(SaleService.class).create(new SaleDtos.Request(null, "FACT", null, null, null, null, null, enLaPeticion,
                turno, "efectivo", "paid", false, null, null, null, List.of(renglon(producto, "1", "5"))), enLaSesion));
    }

    private static SaleDtos.Ticket ticket(SaleDtos.Response venta) {
        return en(() -> ctx.getBean(SaleTicketService.class).ticket(venta.id()));
    }

    @Test
    void lo_que_sale_a_la_vez_se_descuenta_todo() throws Exception {
        Long a = producto(null, "Cemento", null, "90", "1", null, null);
        Long b = producto(null, "Varilla", null, "45", "1", null, null);
        ajustar(a, central, "1000");
        ajustar(b, central, "1000");
        // El primero de cada tipo crea su correlativo; aquí se prueba la existencia, no eso.
        vender("FACT", a, "1", "90");
        vender("RECI", a, "1", "90");
        // Facturas y recibos no comparten correlativo, y un ajuste no lo usa: van de verdad a la vez.
        // Unos piden los productos en un orden y otros al revés.
        List<Callable<Object>> trabajos = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            trabajos.add(() -> vender("FACT", List.of(renglon(a, "1", "90"), renglon(b, "1", "45"))));
            trabajos.add(() -> vender("RECI", List.of(renglon(b, "1", "45"), renglon(a, "1", "90"))));
            trabajos.add(() -> ajustar(a, central, "-1"));
        }
        CountDownLatch salida = new CountDownLatch(1);
        try (var hilos = Executors.newFixedThreadPool(8)) {
            List<Future<Object>> hechos = trabajos.stream().map(t -> hilos.submit(() -> {
                salida.await();
                return t.call();
            })).toList();
            salida.countDown();
            for (Future<Object> f : hechos) f.get();
        }
        assertEquals(0, new BigDecimal(1000 - 2 - 36).compareTo(existencia(a)), "cemento");
        assertEquals(0, new BigDecimal(1000 - 24).compareTo(existencia(b)), "varilla");
    }
}
