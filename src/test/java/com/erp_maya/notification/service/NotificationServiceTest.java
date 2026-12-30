package com.erp_maya.notification.service;

import com.erp_maya.authorization.dto.AuthorizationDtos;
import com.erp_maya.authorization.service.AuthorizationService;
import com.erp_maya.budget.dto.BudgetDtos;
import com.erp_maya.budget.service.BudgetService;
import com.erp_maya.common.TenantContext;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.service.InventoryAlertService;
import com.erp_maya.nav.repository.NavCounterRepository;
import com.erp_maya.notification.dto.NotificationDtos.Notification;
import com.erp_maya.notification.repository.AvisosRepository;
import com.erp_maya.notification.repository.NotifPurchaseRepository;
import com.erp_maya.payable.domain.PurchaseInvoice;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.project.dto.ProjectDtos;
import com.erp_maya.project.service.ProjectService;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.receivable.dto.AgingDtos;
import com.erp_maya.receivable.service.ReceivableAgingService;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La campana: qué dice cada aviso y que nadie reciba (ni se consulte) lo que no puede ver. */
class NotificationServiceTest {

    /** 23/12/2026 20:00 en Guatemala; en UTC ya es 24. */
    private static final Instant AHORA = Instant.parse("2026-12-24T02:00:00Z");
    private static final LocalDate HOY = LocalDate.of(2026, 12, 23);
    private static final Set<String> ADMIN = Set.of("*");

    private final Map<String, Function<Object[], Object>> datos = new HashMap<>();
    private final List<String> consultas = new ArrayList<>();
    private final Map<String, String> ajustes = new HashMap<>();
    private List<String> modulos = List.of("base", "pos", "fel", "purchases", "quotes", "commercial", "salud",
            "inventory_plus", "accounting");
    private List<AuthorizationDtos.Response> porAutorizar = List.of();
    private List<AuthorizationDtos.Response> resueltas = List.of();
    private Map<String, Long> inventario = Map.of();
    private List<ProjectDtos.CostProgress> costos = List.of();
    private List<BudgetDtos.Execution> gastos = List.of();
    private int calculosDeCosto, calculosDeGasto;

    @Test
    void sinPendientesNoHayAvisos() {
        assertEquals(List.of(), avisos(ADMIN));
    }

    @Test
    void quienNoPuedeVerLaPantallaNiConsultaSusDatos() {
        datos.put("citasPorConfirmar", a -> filas(3L, AHORA, AHORA));
        datos.put("pacientesPeor", a -> filas(1L, AHORA));
        assertEquals(List.of(), avisos(Set.of("pos|ver")));
        assertEquals(List.of(), consultas);

        assertEquals(List.of("appointment_new"), tipos(avisos(Set.of("agenda|ver"))));
        assertFalse(consultas.contains("pacientesPeor"));
    }

    @Test
    void sinElModuloDeSaludNoSeConsultanPacientes() {
        modulos = List.of("base", "pos");
        datos.put("pacientesPeor", a -> filas(1L, AHORA));
        avisos(ADMIN);
        assertFalse(consultas.contains("pacientesPeor"));
        assertFalse(consultas.contains("citasPorConfirmar"));
    }

    @Test
    void losDeSaludDicenCuantosYNuncaQuien() {
        datos.put("citasPorConfirmar", a -> filas(2L, Instant.parse("2026-12-24T15:30:00Z"), Instant.parse("2026-12-23T18:00:00Z")));
        datos.put("recordatoriosFallidos", a -> filas(1L, Instant.parse("2026-12-24T16:00:00Z")));
        datos.put("pacientesPeor", a -> filas(1L, Instant.parse("2026-12-23T12:00:00Z")));
        datos.put("controlesVencidos", a -> { assertEquals(HOY, a[1]); return filas(4L, LocalDate.of(2026, 12, 9)); });

        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("1 paciente respondió que sigue peor", "2 citas por confirmar",
                "1 recordatorio de cita no salió", "4 controles vencidos sin agendar"), titulos(l));
        assertEquals("La próxima: 24/12/2026 09:30", l.get(1).body());
        assertEquals(Instant.parse("2026-12-23T18:00:00Z"), l.get(1).createdAt());
        assertEquals("El más antiguo: 09/12/2026", l.get(3).body());
        l.forEach(n -> assertFalse(n.params().containsKey("name")));
    }

    @Test
    void laCajaDeAyerVuelveASalirCadaDia() {
        datos.put("cajasSinCerrar", a -> { assertEquals(HOY, a[1]); return List.of(caja(3L, null)); });
        Notification n = avisos(ADMIN).get(0);
        assertEquals("cash_open-3-2026-12-23", n.id());
        assertEquals("abierta el 28/11/2026", n.body());
        assertNull(n.createdAt());
        assertEquals(LocalDate.of(2026, 11, 28), n.date());
    }

    @Test
    void elCierreDiceSiFaltoOSobro() {
        ajustes.put(AvisosRules.CASH_MIN, "5");
        datos.put("cierresConDiferencia", a -> {
            // Tres días atrás, desde la medianoche de Guatemala.
            assertEquals(Instant.parse("2026-12-20T06:00:00Z"), a[1]);
            assertEquals(new BigDecimal("5"), a[2]);
            return List.of(caja(4L, "-12.5"), caja(5L, "7"));
        });
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("cash_short", "cash_over"), tipos(l));
        assertEquals("Q 12.50", l.get(0).body());
        assertEquals("Faltante en caja: #4", l.get(0).title());
    }

    @Test
    void cotizacionesProspectosCambiosDecisionesYVencimientos() {
        datos.put("prospectos", a -> List.of(cotizacion(1L, "COT-1", "prospecto")));
        datos.put("cambiosPedidos", a -> filas(2L, "COT-2", "Ana", 2L, 40L, AHORA));
        datos.put("decididasPorCliente", a -> List.of(cotizacion(3L, "COT-3", "aprobada"), cotizacion(4L, "COT-4", "rechazada")));
        datos.put("porVencer", a -> {
            assertEquals(HOY, a[1]);
            assertEquals(HOY.plusDays(3), a[2]);
            Quote q = cotizacion(5L, "COT-5", "enviada");
            q.setValidUntil(HOY.plusDays(1));
            return List.of(q);
        });
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("quote_new-1", "quote_change-2-40", "quote_approved-3", "quote_rejected-4", "quote_expiring-5-2026-12-24"),
                l.stream().map(Notification::id).toList());
        assertEquals("Prospecto nuevo: Luis", l.get(0).title());
        assertEquals("Ana · 2 cambios por resolver", l.get(1).body());
        assertEquals("El cliente aprobó COT-3", l.get(2).title());
        assertEquals("Luis · vence el 24/12/2026", l.get(4).body());
        assertTrue(l.stream().allMatch(n -> "quotes".equals(n.route())));
    }

    @Test
    void lasFacturasDeProveedorSeSeparanEnVencidasYPorVencer() {
        PurchaseInvoice vencida = factura(1L, HOY.minusDays(1)), hoy = factura(2L, HOY);
        datos.put("facturasPorPagar", a -> HOY.minusDays(1).equals(a[1]) ? List.of(vencida) : List.of(vencida, hoy));
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("payable_overdue-1", "payable_due-2"), l.stream().map(Notification::id).toList());
        // El saldo, no el total.
        assertEquals("F-1 · Q 60.00 · venció el 22/12/2026", l.get(0).body());
        assertEquals("Pago por vencer: —", l.get(1).title());
    }

    @Test
    void lasOrdenesSinProveedorYLasRecibidasAMediasTambienAvisan() {
        datos.put("abiertas", a -> List.of(new Object[]{1L, "OC-1", null, "pending", HOY}, new Object[]{2L, "OC-2", "Maderas", "partial", HOY}));
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("OC pendiente: OC-1", "OC recibida a medias: OC-2"), titulos(l));
        assertEquals("Sin proveedor", l.get(0).body());
        // El id anterior se conserva: quien ya la había leído no la ve como nueva.
        assertEquals(List.of("po-1", "po-2-partial"), l.stream().map(Notification::id).toList());
    }

    @Test
    void lasAutorizacionesPendientesYLasQueMePidieron() {
        porAutorizar = List.of(solicitud(8L, "pending", null));
        resueltas = List.of(solicitud(9L, "rejected", "Falta el comprobante"));
        List<Notification> l = avisos(Set.of());
        assertEquals(List.of("auth_pending", "auth_rejected"), tipos(l));
        assertEquals("Pide Luis · Q 85.00", l.get(0).body());
        assertEquals("Por Ana · Falta el comprobante", l.get(1).body());
    }

    @Test
    void masDeCincoIgualesSalenEnUnoSolo() {
        datos.put("prospectos", a -> IntStream.rangeClosed(1, 6).mapToObj(i -> cotizacion((long) i, "COT-" + i, "prospecto")).toList());
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("6 prospectos nuevos por atender"), titulos(l));
        assertEquals("quote_new-many-2026-12-23-6", l.get(0).id());
        assertEquals(Map.of("count", 6L, "many", true), l.get(0).params());
    }

    @Test
    void loQueLaEmpresaApagaNoSale() {
        ajustes.put(AvisosRules.DISABLED, "fel_pending");
        datos.put("ventasSinFel", a -> 4L);
        inventario = Map.of("below_min", 1L);
        assertEquals(List.of("1 producto bajo el mínimo"), titulos(avisos(ADMIN)));
        ajustes.clear();
        assertEquals(List.of("4 ventas sin FEL certificada", "1 producto bajo el mínimo"), titulos(avisos(ADMIN)));
    }

    @Test
    void cadaFacturaRechazadaSeAvisaConSuMotivo() {
        datos.put("ventasSinFel", a -> 3L);
        datos.put("facturasRechazadas", a -> filas(9L, "FAC-9", "Ana", new BigDecimal("112"), "El NIT del receptor está inactivo.", AHORA));
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("La SAT rechazó la factura FAC-9", "2 ventas sin FEL certificada"), titulos(l).stream().sorted(java.util.Comparator.reverseOrder()).toList());
        Notification n = l.stream().filter(x -> "fel_rejected".equals(x.type())).findFirst().orElseThrow();
        assertTrue(n.body().contains("El NIT del receptor está inactivo."));
        assertEquals("billing", n.route());
    }

    @Test
    void notasTrasladosYConteos() {
        datos.put("notasSinFel", a -> filas(1L, "NC-1", "Luis", new BigDecimal("50"), "NIT inválido", AHORA));
        datos.put("trasladosEnTransito", a -> filas(2L, "TR-2", "Central", "Zona 10", HOY.minusDays(1), AHORA));
        datos.put("conteosSinCerrar", a -> { assertEquals(HOY, a[1]); return filas(3L, "CNT-3", "Central", HOY.minusDays(2)); });
        datos.put("conteosConDiferencia", a -> filas(4L, "CNT-4", null, 1L, AHORA));
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("Nota de crédito sin FEL: NC-1", "Traslado sin recibir: TR-2", "Conteo sin cerrar: CNT-3",
                "Conteo con diferencias: CNT-4"), titulos(l));
        assertEquals(List.of("Luis · Q 50.00 · NIT inválido", "Central → Zona 10", "Central · del 21/12/2026", "1 producto ajustado"),
                l.stream().map(Notification::body).toList());
    }

    @Test
    void elCostoDelProyectoAvisaDesdeElPorcentajeYCuandoSePasa() {
        costos = List.of(proyecto(1L, "1000", "799.99"), proyecto(2L, "1000", "800"), proyecto(3L, "1000", "999.99"), proyecto(4L, "1000", "1200"));
        List<Notification> l = avisos(ADMIN);
        // 99.9 % todavía no se pasa.
        assertEquals(List.of("project_near-2", "project_near-3", "project_over-4"), l.stream().map(Notification::id).toList());
        assertEquals("Costo al 120 % de lo contratado: PRY-4", l.get(2).title());
        assertEquals("Cocina · Q 1200.00 de Q 1000.00", l.get(2).body());
    }

    @Test
    void loCaroDeCalcularNoSeRepiteEnCadaConsulta() {
        NotificationService s = servicio();
        s.list(1L, ADMIN, AHORA);
        s.list(2L, ADMIN, AHORA.plusSeconds(60));
        assertEquals(1, calculosDeCosto);
        assertEquals(1, calculosDeGasto);
        s.list(1L, ADMIN, AHORA.plusSeconds(301));
        assertEquals(2, calculosDeCosto);
        assertEquals(2, calculosDeGasto);
    }

    @Test
    void elPresupuestoComparaElGastoDelAnioPorDepartamento() {
        gastos = List.of(gasto("Marketing", "1000", "850"), gasto("Gastos", "1000", "1000"),
                // Sin presupuesto no hay contra qué comparar; con poco gasto no se avisa.
                gasto("Admin", "0", "5"), gasto("Costo", "1000", "10"));
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("Marketing: 85 % del presupuesto 2026", "Gastos: 100 % del presupuesto 2026"), titulos(l));
        assertEquals(List.of("budget_near", "budget_over"), tipos(l));
        assertEquals("Q 850.00 de Q 1000.00", l.get(0).body());
    }

    @Test
    void sinConciliarAvisaDesdeElDiaConfigurado() {
        datos.put("cuentasSinConciliar", a -> {
            // Diciembre: vale un estado de cuenta fechado del 25 de noviembre en adelante.
            assertEquals(LocalDate.of(2026, 11, 25), a[1]);
            assertEquals(Instant.parse("2026-12-01T06:00:00Z"), a[2]);
            return List.of(new Object[]{1L, "BI", "Monetaria", LocalDate.of(2026, 10, 31)}, new Object[]{2L, "BAC", null, null});
        });
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("Sin conciliar noviembre 2026: BI · Monetaria", "Sin conciliar noviembre 2026: BAC"), titulos(l));
        assertEquals(List.of("Última conciliación: 31/10/2026", "Nunca se ha conciliado"), l.stream().map(Notification::body).toList());
        assertEquals("bank_unreconciled-1-2026-11", l.get(0).id());
        ajustes.put(AvisosRules.RECONCILE_DAY, "24");
        assertEquals(List.of(), avisos(ADMIN));
    }

    @Test
    void laConciliacionQueNoCuadroYLosPaquetesPorVencer() {
        datos.put("conciliacionesConDiferencia", a -> filas(5L, "BI", null, "USD", new BigDecimal("-30.5"), LocalDate.of(2026, 11, 30), AHORA));
        datos.put("paquetesPorVencer", a -> {
            assertEquals(HOY.plusDays(15), a[2]);
            return filas(6L, "Fisioterapia 10", "EXP-7", 3, HOY.plusDays(4));
        });
        List<Notification> l = avisos(ADMIN);
        assertEquals(List.of("package_expiring", "bank_difference"), tipos(l));
        assertEquals("Expediente EXP-7 · quedan 3 sesiones · vence el 27/12/2026", l.get(0).body());
        assertFalse(l.get(0).params().containsKey("name"));
        assertEquals("USD 30.50 · estado de cuenta del 30/11/2026", l.get(1).body());
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private List<Notification> avisos(Set<String> permisos) {
        List<Notification> l = servicio().list(1L, permisos, AHORA);
        consultas.remove("findByCompanyId");
        return l;
    }

    private NotificationService servicio() {
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        InventoryAlertService alertas = new InventoryAlertService(null, null, null, null, null, null, null, null) {
            @Override public StockDtos.AlertReport alerts() { return new StockDtos.AlertReport(inventario, 0, List.of()); }
        };
        ReceivableAgingService cobros = new ReceivableAgingService(null, null, null, null) {
            @Override public AgingDtos.Aging aging() {
                return new AgingDtos.Aging(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0, 0, List.of(), List.of(), List.of());
            }
        };
        AuthorizationService autorizaciones = new AuthorizationService(null, null, null, null, null, null, null, null, null, null) {
            @Override public List<AuthorizationDtos.Response> pendientesPara(Long userId) { return porAutorizar; }
            @Override public List<AuthorizationDtos.Response> resueltasPara(Long userId, Instant desde) { return resueltas; }
        };
        SubscriptionService plan = new SubscriptionService(null, null, null, null, null) {
            @Override public List<String> modules(Long companyId) { return modulos; }
        };
        datos.put("findByCompanyId", a -> ajustes.entrySet().stream().map(e -> {
            CompanySetting s = new CompanySetting();
            s.setSettingKey(e.getKey());
            s.setSettingValue(e.getValue());
            return s;
        }).toList());
        ProjectService proyectos = new ProjectService(null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null, null, null, null) {
            @Override public List<ProjectDtos.CostProgress> costProgress() { calculosDeCosto++; return costos; }
        };
        BudgetService presupuestos = new BudgetService(null, null, null, null, null) {
            @Override public List<BudgetDtos.Execution> expensesByDepartment(int anio) {
                assertEquals(2026, anio);
                calculosDeGasto++;
                return gastos;
            }
        };
        return new NotificationService(alertas, cobros, repo(NotifPurchaseRepository.class), repo(AvisosRepository.class),
                repo(NavCounterRepository.class), autorizaciones, repo(CompanySettingRepository.class), plan, proyectos, presupuestos, tenant);
    }

    /** Responde con `datos`; lo demás, vacío. Anota qué se consultó. */
    private <T> T repo(Class<T> tipo) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            consultas.add(m.getName());
            Function<Object[], Object> f = datos.get(m.getName());
            if (f != null) return f.apply(args);
            if (m.getReturnType() == long.class) return 0L;
            // Los conteos siempre traen una fila, con 0.
            return Set.of("citasPorConfirmar", "recordatoriosFallidos", "pacientesPeor", "controlesVencidos").contains(m.getName())
                    ? filas(0L, null, null) : List.of();
        }));
    }

    private static BudgetDtos.Execution gasto(String departamento, String previsto, String real) {
        return new BudgetDtos.Execution(1L, departamento, new BigDecimal(previsto), new BigDecimal(real));
    }

    private static List<Object[]> filas(Object... fila) {
        List<Object[]> l = new ArrayList<>();
        l.add(fila);
        return l;
    }

    private static List<String> titulos(List<Notification> l) { return l.stream().map(Notification::title).toList(); }
    private static List<String> tipos(List<Notification> l) { return l.stream().map(Notification::type).toList(); }

    private static ProjectDtos.CostProgress proyecto(Long id, String contratado, String ejecutado) {
        return new ProjectDtos.CostProgress(id, "PRY-" + id, "Cocina", "GTQ", new BigDecimal(contratado), new BigDecimal(ejecutado));
    }

    private static CashRegister caja(Long id, String diferencia) {
        CashRegister r = new CashRegister();
        r.setId(id);
        r.setBusinessDate(LocalDate.of(2026, 11, 28));
        if (diferencia != null) r.setDifference(new BigDecimal(diferencia));
        r.setClosedAt(AHORA);
        return r;
    }

    private static Quote cotizacion(Long id, String doc, String estado) {
        Quote q = new Quote();
        q.setId(id);
        q.setDocNumber(doc);
        q.setClientName("Luis");
        q.setStatus(estado);
        return q;
    }

    private static PurchaseInvoice factura(Long id, LocalDate vence) {
        PurchaseInvoice i = new PurchaseInvoice();
        i.setId(id);
        i.setDocNumber("F-" + id);
        i.setAmount(new BigDecimal("100"));
        i.setPaidAmount(new BigDecimal("40"));
        i.setDueDate(vence);
        return i;
    }

    private static AuthorizationDtos.Response solicitud(Long id, String estado, String motivo) {
        List<AuthorizationDtos.StepResponse> pasos = motivo == null ? List.of()
                : List.of(new AuthorizationDtos.StepResponse(1L, 2L, "Ana", estado, motivo, AHORA));
        return new AuthorizationDtos.Response(id, "pos_discount", "Descuento", null, 1L, "Luis", null, null, new BigDecimal("85"),
                "GTQ", null, null, estado, "tray", null, null, null, AHORA, AHORA, pasos, null, null);
    }
}
