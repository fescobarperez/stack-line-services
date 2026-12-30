package com.erp_maya.pos;

import com.erp_maya.catalog.dto.CategoryRequest;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.service.CategoryService;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.common.TenantContext;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.pos.dto.PosProductDtos;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.PosProductService;
import com.erp_maya.pos.service.SaleService;
import io.micronaut.context.ApplicationContext;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.context.ServerRequestContext;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

/**
 * Una ferretería con dos sucursales y un turno abierto, en la base desechable que
 * explica {@link CajaRapidaDbTest}. Cada clase de prueba crea su propia empresa.
 */
abstract class CajaConBase {

    protected static final String URL = System.getenv("ERP_TEST_DB_URL");
    protected static final String CLAVE = System.getenv("ERP_TEST_DB_PASSWORD");
    protected static final AtomicLong SERIE = new AtomicLong(System.nanoTime() % 1_000_000_000L);

    protected static ApplicationContext ctx;
    protected static long empresa;
    protected static long central;
    protected static long zona4;
    protected static long turno;

    @BeforeAll
    static void arrancar() throws SQLException {
        ctx = ApplicationContext.run(Map.of(
                "datasources.default.url", URL,
                "datasources.default.password", CLAVE,
                "micronaut.security.token.jwt.signatures.secret.generator.secret", "solo-para-pruebas-".repeat(4),
                "erp.credentials.key", "clave-de-prueba-de-mas-de-32-caracteres",
                "erp.fel.retry.enabled", "false",   // Cada clase abre su propio ERP sobre la misma base.
                "micronaut.server.port", -1), "test");
        empresa = nuevo("INSERT INTO companies (name) VALUES ('Ferretería de prueba') RETURNING id");
        central = nuevo("INSERT INTO branches (company_id, name) VALUES (?, 'Central') RETURNING id", empresa);
        zona4 = nuevo("INSERT INTO branches (company_id, name) VALUES (?, 'Zona 4') RETURNING id", empresa);
        long caja = nuevo("INSERT INTO cash_points (company_id, branch_id, code, name) VALUES (?, ?, 'C1', 'Caja 1') RETURNING id",
                empresa, central);
        turno = nuevo("INSERT INTO cash_registers (company_id, branch_id, cash_point_id, business_date) VALUES (?, ?, ?, ?) RETURNING id",
                empresa, central, caja, java.sql.Date.valueOf(LocalDate.now()));
        ctx.getBean(com.erp_maya.accounting.service.PostingDefaultsService.class).seed(empresa);
    }

    @AfterAll
    static void apagar() {
        if (ctx != null) ctx.close();
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    /** Como si llegara una petición de la empresa: de ahí toman los servicios a quién pertenece. */
    protected static <T> T en(Supplier<T> que) {
        Supplier<T> conEmpresa = () -> {
            ctx.getBean(TenantContext.class).setCompanyId(empresa);
            return que.get();
        };
        return ServerRequestContext.with(HttpRequest.GET("/"), conEmpresa);
    }

    protected static Long categoria(String nombre, Long padre) {
        return en(() -> ctx.getBean(CategoryService.class).create(new CategoryRequest(nombre, null, padre, null))).id();
    }

    protected static Long producto(String sku, String nombre, Long categoria, String precio, String paso, String marca, List<String> codigos) {
        return en(() -> ctx.getBean(ProductService.class).create(ficha(sku == null ? "P-" + SERIE.incrementAndGet() : sku, nombre,
                categoria, precio, paso, marca, codigos))).id();
    }

    protected static ProductRequest ficha(String sku, String nombre, Long categoria, String precio, String paso, String marca,
                                        List<String> codigos) {
        return new ProductRequest(sku, nombre, categoria, new BigDecimal(precio), BigDecimal.ONE, "Unidad", null, null, null, null, null, null,
                null, null, null, null, null, null, "Para agua potable", null, null, null, null, marca, codigos,
                paso == null ? null : new BigDecimal(paso), null);
    }

    protected static List<PosProductDtos.Product> buscar(String q) {
        return en(() -> ctx.getBean(PosProductService.class).list(q, null, central, null, null, 0, 40)).getContent();
    }

    protected static List<Long> ids(String q) {
        return buscar(q).stream().map(PosProductDtos.Product::id).toList();
    }

    protected static Object ajustar(Long producto, long sucursal, String cantidad) {
        return en(() -> ctx.getBean(StockService.class).adjust(new StockDtos.AdjustmentRequest(producto, sucursal,
                new BigDecimal(cantidad), null, "prueba", null, null, null, null), null));
    }

    protected static SaleDtos.ItemRequest renglon(Long producto, String cantidad, String precio) {
        return new SaleDtos.ItemRequest(producto, null, new BigDecimal(cantidad), new BigDecimal(precio), null, null, null);
    }

    protected static SaleDtos.Response vender(String tipo, Long producto, String cantidad, String precio) {
        return vender(tipo, List.of(renglon(producto, cantidad, precio)));
    }

    protected static SaleDtos.Response vender(String tipo, List<SaleDtos.ItemRequest> renglones) {
        return en(() -> ctx.getBean(SaleService.class).create(new SaleDtos.Request(null, tipo, null, null, null, null, central, null,
                turno, "efectivo", "paid", false, null, null, null, renglones), null));
    }

    protected static BigDecimal existencia(Long producto) {
        try (Connection c = DriverManager.getConnection(URL, "erp_maya", CLAVE);
             PreparedStatement ps = c.prepareStatement("SELECT sum(quantity) FROM product_stock WHERE product_id = ?")) {
            ps.setLong(1, producto);
            ResultSet r = ps.executeQuery();
            r.next();
            return r.getBigDecimal(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static Connection conexion() throws SQLException {
        return DriverManager.getConnection(URL, "erp_maya", CLAVE);
    }

    protected static long nuevo(String sql, Object... valores) throws SQLException {
        try (Connection c = DriverManager.getConnection(URL, "erp_maya", CLAVE); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < valores.length; i++) ps.setObject(i + 1, valores[i]);
            ResultSet r = ps.executeQuery();
            r.next();
            return r.getLong(1);
        }
    }
}
