package com.erp_maya.pos;

import com.erp_maya.authorization.service.AuthorizationDefaults;
import com.erp_maya.catalog.dto.ProductRequest;
import com.erp_maya.catalog.dto.ProductRequest.SaleUnit;
import com.erp_maya.catalog.dto.ProductResponse;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.partner.dto.ClientDtos;
import com.erp_maya.partner.service.ClientService;
import com.erp_maya.pos.dto.CashRegisterDtos;
import com.erp_maya.pos.dto.PosOptionsDtos;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.CashRegisterService;
import com.erp_maya.pos.service.PosCreditService;
import com.erp_maya.pos.service.SaleService;
import com.erp_maya.pos.service.SaleTicketService;
import com.erp_maya.pos.service.SaleVoidService;
import com.erp_maya.settings.dto.CompanySettingDtos;
import com.erp_maya.settings.service.CompanySettingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Vender al crédito en la caja y vender sin existencia. Cómo correrla: {@link CajaRapidaDbTest}. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class CreditoYExistenciaDbTest extends CajaConBase {

    private static Long cajero;

    @BeforeEach
    void comoRecienCreada() {
        en(() -> { ctx.getBean(AuthorizationDefaults.class).seed(empresa); return null; });
        ajuste("pos.credit_enabled", "false");
        ajuste("pos.credit_requires_limit", "true");
        ajuste("pos.stock_policy", "avisar");
    }

    // ── Crédito ──────────────────────────────────────────────────────────

    @Test
    void apagado_la_caja_no_vende_al_credito_y_sin_cliente_no_vende_nadie() {
        Long taladro = producto("Taladro", "350", "10");
        Long constructora = cliente("5000", 30);
        assertEquals("La caja no vende al crédito. Se activa en Configuración → Punto de venta.",
                rechazada(alCredito(constructora, null, renglon(taladro, "1", "350"))));
        ajuste("pos.credit_enabled", "true");
        assertEquals("Una venta al crédito necesita un cliente: sin él no hay a quién cobrarle.",
                rechazada(alCredito(null, null, renglon(taladro, "1", "350"))));
        assertEquals("10.000", existencia(taladro).toPlainString());
    }

    @Test
    void al_credito_no_suma_al_dinero_del_turno_y_el_corte_lo_muestra_aparte() {
        ajuste("pos.credit_enabled", "true");
        Long taladro = producto("Taladro", "350", "10");
        Long constructora = cliente("5000", 30);
        CashRegisterDtos.Response antes = turnoDeHoy();
        PosOptionsDtos.Credit limpio = credito(constructora);
        assertTrue(limpio.allowed());
        assertEquals("5000.00", limpio.available().toPlainString());
        assertEquals(LocalDate.now().plusDays(30), limpio.dueDate());

        SaleDtos.Response venta = vender(alCredito(constructora, null, renglon(taladro, "2", "350")));
        assertTrue(venta.credit());
        assertEquals(LocalDate.now().plusDays(30), venta.dueDate());
        assertEquals("8.000", existencia(taladro).toPlainString());

        CashRegisterDtos.Response despues = turnoDeHoy();
        assertEquals(antes.salesTotal(), despues.salesTotal());
        assertEquals(antes.salesCash(), despues.salesCash());
        assertEquals(0, new BigDecimal("700").compareTo(despues.salesCredit().subtract(antes.salesCredit())));
        PosOptionsDtos.Credit debe = credito(constructora);
        assertEquals("700.00", debe.balance().toPlainString());
        assertEquals("4300.00", debe.available().toPlainString());

        SaleDtos.Ticket ticket = en(() -> ctx.getBean(SaleTicketService.class).ticket(venta.id()));
        assertEquals(new SaleDtos.TicketCredit(LocalDate.now().plusDays(30), true), ticket.onCredit());

        // Anulada, el cliente ya no debe y el dato del turno baja.
        en(() -> ctx.getBean(SaleVoidService.class).anular(venta.id(), "Se cobró de más", null));
        assertEquals(antes.salesCredit(), turnoDeHoy().salesCredit());
        assertEquals("0.00", credito(constructora).balance().setScale(2).toPlainString());
        assertEquals("10.000", existencia(taladro).toPlainString());
        assertEquals(antes.salesTotal(), turnoDeHoy().salesTotal());
    }

    @Test
    void sin_limite_definido_solo_si_la_empresa_lo_permite() {
        ajuste("pos.credit_enabled", "true");
        Long taladro = producto("Taladro", "350", "10");
        Long vecino = cliente("0", 0);
        assertEquals("no_limit", credito(vecino).reason());
        assertNull(credito(vecino).limit());
        assertTrue(rechazada(alCredito(vecino, null, renglon(taladro, "1", "350"))).contains("no tiene límite de crédito"));

        ajuste("pos.credit_requires_limit", "false");
        assertTrue(credito(vecino).allowed());
        assertNull(credito(vecino).available());
        assertEquals("350.00", vender(alCredito(vecino, null, renglon(taladro, "1", "350"))).total().toPlainString());
    }

    @Test
    void pasarse_del_limite_pide_la_autorizacion_de_ese_cliente() {
        ajuste("pos.credit_enabled", "true");
        Long taladro = producto("Taladro", "350", "10");
        Long constructora = cliente("600", 15);
        vender(alCredito(constructora, null, renglon(taladro, "1", "350")));
        String falta = rechazada(alCredito(constructora, null, renglon(taladro, "1", "350")));
        assertTrue(falta.contains("quedaría debiendo Q 700.00 y su límite de crédito es Q 600.00. Requiere autorización de Supervisor."), falta);
        Long permiso = autorizada("credit_limit", "350", "116.667", "{\"clienteId\":" + constructora + "}");
        assertEquals("350.00", vender(alCredito(constructora, permiso, renglon(taladro, "1", "350"))).total().toPlainString());
    }

    @Test
    void a_un_bloqueado_no_se_le_fia() {
        ajuste("pos.credit_enabled", "true");
        ajuste("clients.blocked_scope", "credit");
        Long taladro = producto("Taladro", "350", "10");
        Long moroso = en(() -> ctx.getBean(ClientService.class).create(ficha("5000", 30, "blocked"), Set.of("clients|editar"))).id();
        assertEquals("blocked", credito(moroso).reason());
        assertTrue(rechazada(alCredito(moroso, null, renglon(taladro, "1", "350"))).contains("no se le puede vender al crédito"));
    }

    /** El correlativo de la factura las pone en fila: la segunda ya lee lo que se fio en la primera. */
    @Test
    void dos_cajas_a_la_vez_no_pasan_el_limite() throws Exception {
        ajuste("pos.credit_enabled", "true");
        Long taladro = producto("Taladro", "350", "50");
        Long martillo = producto("Martillo", "350", "50");
        for (int vuelta = 0; vuelta < 5; vuelta++) {
            Long constructora = cliente("600", 15);
            CyclicBarrier salida = new CyclicBarrier(2);
            try (ExecutorService cajas = Executors.newFixedThreadPool(2)) {
                List<Callable<Boolean>> dos = List.of(
                        () -> intenta(salida, alCredito(constructora, null, renglon(taladro, "1", "350"))),
                        () -> intenta(salida, alCredito(constructora, null, renglon(martillo, "1", "350"))));
                long pasaron = 0;
                for (var f : cajas.invokeAll(dos)) if (f.get()) pasaron++;
                assertEquals(1, pasaron);
            }
            assertEquals("350.00", credito(constructora).balance().toPlainString());
        }
    }

    /** Facturar un avance al crédito es trabajo de oficina: no depende de lo que haga la caja. */
    @Test
    void la_factura_de_un_proyecto_no_depende_de_la_caja() throws SQLException {
        Long constructora = cliente("0", 30);
        long proyecto = nuevo("INSERT INTO projects (company_id, code, name, client_id) VALUES (?, ?, 'Techo', ?) RETURNING id",
                empresa, "PRY-" + SERIE.incrementAndGet(), constructora);
        SaleDtos.Response factura = en(() -> ctx.getBean(SaleService.class).create(new SaleDtos.Request(null, null, null, null, null, constructora,
                central, null, null, "credito", null, true, null, null, proyecto,
                List.of(new SaleDtos.ItemRequest(null, "Avance", BigDecimal.ONE, new BigDecimal("900"), null, null, null))), null));
        assertEquals(LocalDate.now().plusDays(30), factura.dueDate());
        assertFalse(en(() -> ctx.getBean(SaleTicketService.class).ticket(factura.id())).onCredit().signature());
    }

    // ── Existencia ───────────────────────────────────────────────────────

    @Test
    void avisar_vende_como_siempre() {
        Long taladro = producto("Taladro", "350", "2");
        vender("FACT", taladro, "5", "350");
        assertEquals("-3.000", existencia(taladro).toPlainString());
    }

    @Test
    void bloquear_no_deja_y_cuenta_todas_las_unidades_del_producto() {
        ProductResponse clavo = en(() -> ctx.getBean(ProductService.class).create(new ProductRequest("CLV-" + SERIE.incrementAndGet(), "Clavo", null,
                new BigDecimal("0.50"), BigDecimal.ONE, "Unidad", null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, List.of(new SaleUnit(null, "Caja", new BigDecimal("100"), new BigDecimal("40"), null, null, null)), null)));
        ajustar(clavo.id(), central, "150");
        ajuste("pos.stock_policy", "bloquear");
        Long caja = clavo.saleUnits().get(0).id();
        SaleDtos.ItemRequest unaCaja = new SaleDtos.ItemRequest(clavo.id(), null, BigDecimal.ONE, new BigDecimal("40"), null, null, null, caja);
        assertEquals("No alcanza la existencia en Central de Clavo (hay 150 y se piden 160).",
                assertThrows(IllegalStateException.class, () -> vender("FACT", List.of(unaCaja, renglon(clavo.id(), "60", "0.50")))).getMessage());
        assertEquals("150.000", existencia(clavo.id()).toPlainString());
        vender("FACT", List.of(unaCaja, renglon(clavo.id(), "50", "0.50")));
        assertEquals("0.000", existencia(clavo.id()).toPlainString());
        // Lo que hay en otra sucursal no se puede entregar aquí.
        ajustar(clavo.id(), zona4, "500");
        assertTrue(assertThrows(IllegalStateException.class, () -> vender("FACT", clavo.id(), "1", "0.50")).getMessage().contains("hay 0 y se piden 1"));
    }

    @Test
    void autorizar_pide_la_autorizacion_y_la_gasta() {
        Long taladro = producto("Taladro", "350", "2");
        ajuste("pos.stock_policy", "autorizar");
        assertEquals("No alcanza la existencia en Central de Taladro (hay 2 y se piden 5). Requiere autorización de Supervisor.",
                assertThrows(IllegalStateException.class, () -> vender("FACT", taladro, "5", "350")).getMessage());
        vender("FACT", taladro, "1", "350");   // alcanza: no pide nada

        Long corta = autorizada("pos_no_stock", "350", "50", "{}");
        assertTrue(rechazada(conPermiso(taladro, "5", corta)).contains("se aprobó por Q 350.00 y esto suma Q 1400.00"));
        Long buena = autorizada("pos_no_stock", "1400", "80", "{}");
        assertEquals("1750.00", vender(conPermiso(taladro, "5", buena)).total().toPlainString());
        assertEquals("-4.000", existencia(taladro).toPlainString());
        assertTrue(rechazada(conPermiso(taladro, "1", buena)).contains("ya se usó"));
    }

    @Test
    void la_caja_sabe_como_vender() {
        ajuste("pos.stock_policy", "bloquear");
        assertEquals(new PosOptionsDtos.Options(false, true, "bloquear"), en(() -> ctx.getBean(PosCreditService.class).options()));
        ajuste("pos.credit_enabled", "true");
        ajuste("pos.stock_policy", "cualquier cosa");
        assertEquals(new PosOptionsDtos.Options(true, true, "avisar"), en(() -> ctx.getBean(PosCreditService.class).options()));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static Long producto(String nombre, String precio, String hay) {
        Long id = producto(null, nombre, null, precio, null, null, null);
        ajustar(id, central, hay);
        return id;
    }

    private static ClientDtos.Request ficha(String limite, int plazo, String estado) {
        return new ClientDtos.Request("Constructora " + SERIE.incrementAndGet(), "CF", null, null, null, null, new BigDecimal(limite), plazo, null,
                estado, null, null, null);
    }

    private static Long cliente(String limite, int plazo) {
        return en(() -> ctx.getBean(ClientService.class).create(ficha(limite, plazo, "active"), Set.of("clients|editar"))).id();
    }

    private static void ajuste(String clave, String valor) {
        en(() -> ctx.getBean(CompanySettingService.class).put(clave, new CompanySettingDtos.Request(valor, "pos")));
    }

    private static PosOptionsDtos.Credit credito(Long cliente) {
        return en(() -> ctx.getBean(PosCreditService.class).credit(cliente));
    }

    private static CashRegisterDtos.Response turnoDeHoy() {
        return en(() -> ctx.getBean(CashRegisterService.class).get(turno));
    }

    private static SaleDtos.Request alCredito(Long cliente, Long permiso, SaleDtos.ItemRequest renglon) {
        return new SaleDtos.Request(null, "FACT", null, null, null, cliente, central, null, turno, "credito", null, true, null, null, null,
                List.of(renglon), null, null, permiso, null);
    }

    private static SaleDtos.Request conPermiso(Long producto, String cantidad, Long permiso) {
        return new SaleDtos.Request(null, "FACT", null, null, null, null, central, null, turno, "efectivo", null, false, null, null, null,
                List.of(renglon(producto, cantidad, "350")), null, null, null, permiso);
    }

    private static SaleDtos.Response vender(SaleDtos.Request venta) {
        return en(() -> ctx.getBean(SaleService.class).create(venta, null));
    }

    private static String rechazada(SaleDtos.Request venta) {
        return assertThrows(IllegalStateException.class, () -> vender(venta)).getMessage();
    }

    private static boolean intenta(CyclicBarrier salida, SaleDtos.Request venta) throws Exception {
        salida.await();
        try {
            vender(venta);
            return true;
        } catch (IllegalStateException limite) {
            assertTrue(limite.getMessage().contains("Requiere autorización"), limite.getMessage());
            return false;
        }
    }

    /** Una que ya aprobó un superior. */
    private static Long autorizada(String tipo, String monto, String porcentaje, String detalle) {
        try {
            if (cajero == null) {
                cajero = nuevo("INSERT INTO users (company_id, name, email, password_hash) VALUES (?, 'Cajero', ?, 'x') RETURNING id",
                        empresa, "cajero" + SERIE.incrementAndGet() + "@prueba.local");
            }
            return nuevo("INSERT INTO authorization_requests (company_id, type_id, requested_by, resolution_mode, amount, percent, payload, status, branch_id) "
                    + "SELECT ?, id, ?, 'pin', ?, ?, ?::jsonb, 'approved', ? FROM authorization_types WHERE company_id = ? AND code = ? RETURNING id",
                    empresa, cajero, new BigDecimal(monto), new BigDecimal(porcentaje), detalle, central, empresa, tipo);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
