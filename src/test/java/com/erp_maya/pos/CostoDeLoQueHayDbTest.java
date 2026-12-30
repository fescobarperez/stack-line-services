package com.erp_maya.pos;

import com.erp_maya.accounting.service.InventoryCheckService;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.purchasing.dto.PurchaseOrderDtos;
import com.erp_maya.purchasing.service.PurchaseOrderService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Lo que entra sin una compra también fija el costo promedio, y la bodega sigue
 * valiendo lo que dice la contabilidad. Cómo correrla: {@link CajaRapidaDbTest}.
 */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class CostoDeLoQueHayDbTest extends CajaConBase {

    @Test
    void la_primera_compra_promedia_con_la_existencia_inicial() throws SQLException {
        Long p = conCosto("10");
        mover(p, central, "100", "inicial");
        igual("10", promedio(p));
        cuadra();

        comprar(p, "100", "20");
        igual("15", promedio(p));
        cuadra();
    }

    /** El costo de la ficha es una referencia: cambiarlo no le cambia el valor a lo que ya está en bodega. */
    @Test
    void cambiar_el_costo_de_la_ficha_no_revalua_la_bodega() throws SQLException {
        Long p = conCosto("10");
        mover(p, central, "100", "inicial");
        costo(p, "18");
        cuadra();

        comprar(p, "100", "20");
        igual("15", promedio(p));
        cuadra();
    }

    @Test
    void un_sobrante_tambien_fija_el_promedio() throws SQLException {
        Long p = conCosto("10");
        mover(p, central, "10", null);
        igual("10", promedio(p));
        comprar(p, "10", "20");
        igual("15", promedio(p));
        cuadra();
    }

    /** Lo que se ajustó cuando el promedio no se guardaba se arregla solo con la siguiente compra. */
    @Test
    void lo_que_ya_estaba_sin_promedio_cuenta_al_costo_de_la_ficha() throws SQLException {
        Long p = conCosto("10");
        mover(p, central, "100", "inicial");
        nuevo("UPDATE products SET avg_cost = NULL WHERE id = ? RETURNING id", p);
        comprar(p, "100", "20");
        igual("15", promedio(p));
        cuadra();
    }

    /** Con la bodega vacía, la existencia inicial entra al costo de la ficha: así se corrige uno mal escrito. */
    @Test
    void un_costo_mal_escrito_se_corrige_sacando_y_volviendo_a_entrar() throws SQLException {
        Long p = conCosto("5");
        mover(p, central, "10", "inicial");
        costo(p, "50");
        igual("5", promedio(p));

        mover(p, central, "-10", null);
        mover(p, central, "10", "inicial");
        igual("50", promedio(p));
        cuadra();

        // Con existencia en otra sucursal no se empieza de cero: entra al promedio.
        costo(p, "80");
        mover(p, zona4, "10", "inicial");
        igual("50", promedio(p));
        cuadra();
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static Long conCosto(String costo) throws SQLException {
        Long p = producto(null, "Cemento gris " + SERIE.incrementAndGet(), null, "95", null, null, null);
        costo(p, costo);
        return p;
    }

    private static void costo(Long producto, String costo) throws SQLException {
        nuevo("UPDATE products SET cost = ? WHERE id = ? RETURNING id", new BigDecimal(costo), producto);
    }

    private static void mover(Long producto, long sucursal, String cantidad, String motivo) {
        en(() -> ctx.getBean(StockService.class).adjust(new StockDtos.AdjustmentRequest(producto, sucursal,
                new BigDecimal(cantidad), null, null, null, null, null, motivo), null));
    }

    private static void comprar(Long producto, String cantidad, String costo) {
        en(() -> {
            PurchaseOrderService compras = ctx.getBean(PurchaseOrderService.class);
            Long orden = compras.create(new PurchaseOrderDtos.Request(null, null, central, null, LocalDate.now(), null,
                    List.of(new PurchaseOrderDtos.ItemRequest(producto, new BigDecimal(cantidad), new BigDecimal(costo))))).id();
            return compras.receive(orden, null, null);
        });
    }

    private static BigDecimal promedio(Long producto) {
        BigDecimal v = en(() -> ctx.getBean(ProductService.class).get(producto)).avgCost();
        return v == null ? BigDecimal.ZERO : v;
    }

    private static void cuadra() {
        var c = en(() -> ctx.getBean(InventoryCheckService.class).check(null));
        assertEquals(0, c.difference().signum(), "bodega " + c.warehouse() + ", contabilidad " + c.ledger());
    }

    private static void igual(String esperado, BigDecimal v) {
        assertEquals(0, new BigDecimal(esperado).compareTo(v), "se esperaba " + esperado + " y dio " + v);
    }
}
