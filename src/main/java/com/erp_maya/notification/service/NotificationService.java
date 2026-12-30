package com.erp_maya.notification.service;

import com.erp_maya.authorization.dto.AuthorizationDtos;
import com.erp_maya.authorization.service.AuthorizationService;
import com.erp_maya.budget.dto.BudgetDtos;
import com.erp_maya.budget.service.BudgetService;
import com.erp_maya.common.TenantContext;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.service.InventoryAlertService;
import com.erp_maya.nav.repository.NavCounterRepository;
import com.erp_maya.nav.service.NavCounterService;
import com.erp_maya.notification.dto.NotificationDtos.Notification;
import com.erp_maya.notification.repository.AvisosRepository;
import com.erp_maya.notification.repository.NotifPurchaseRepository;
import com.erp_maya.payable.domain.PurchaseInvoice;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.project.dto.ProjectDtos;
import com.erp_maya.project.service.ProjectService;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.receivable.dto.AgingDtos.InvoiceRow;
import com.erp_maya.receivable.service.ReceivableAgingService;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * La campana: avisos calculados al momento, solo los que le tocan a quien
 * pregunta ({@link AvisosRules}). No hay tabla; el estado leído/no leído lo
 * maneja el cliente por `id`, así que el id cambia cuando el aviso debe volver
 * a salir como no leído (otra cantidad, otro día).
 *
 * Cuando un mismo aviso se repite más de {@link #MAXIMO} veces sale uno solo
 * con la cantidad: el detalle está en su pantalla.
 */
@Singleton
public class NotificationService {

    static final ZoneId ZONA = ZoneId.of("America/Guatemala");
    static final int MAXIMO = 5;
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Un estado de cuenta fechado hasta estos días antes de fin de mes cuenta como el del mes. */
    private static final int MARGEN_CORTE = 6;
    /** Lo caro de calcular se guarda este rato, en vez de repetirlo cada minuto por persona. */
    private static final Duration VIGENCIA = Duration.ofMinutes(5);
    private static final DateTimeFormatter MES = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.forLanguageTag("es"));
    private static final DateTimeFormatter DIA_HORA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final InventoryAlertService inventoryAlerts;
    private final ReceivableAgingService aging;
    private final NotifPurchaseRepository purchases;
    private final AvisosRepository avisos;
    private final NavCounterRepository contadores;
    private final AuthorizationService authorizations;
    private final CompanySettingRepository settings;
    private final SubscriptionService subscriptions;
    private final ProjectService projects;
    private final BudgetService budgets;
    private final TenantContext tenant;

    public NotificationService(InventoryAlertService inventoryAlerts, ReceivableAgingService aging,
                               NotifPurchaseRepository purchases, AvisosRepository avisos,
                               NavCounterRepository contadores, AuthorizationService authorizations,
                               CompanySettingRepository settings, SubscriptionService subscriptions,
                               ProjectService projects, BudgetService budgets, TenantContext tenant) {
        this.inventoryAlerts = inventoryAlerts;
        this.aging = aging;
        this.purchases = purchases;
        this.avisos = avisos;
        this.contadores = contadores;
        this.authorizations = authorizations;
        this.settings = settings;
        this.subscriptions = subscriptions;
        this.projects = projects;
        this.budgets = budgets;
        this.tenant = tenant;
    }

    /** Tipo de alerta de inventario → tipo de notificación, singular, plural y detalle. «attention» queda solo en la pantalla. */
    private static final String[][] ALERTAS_INVENTARIO = {
            {"expired", "lot_expired", "%d lote vencido con existencia", "%d lotes vencidos con existencia", "Dalos de baja en Inventario → Alertas"},
            {"expiring", "expiry", "%d lote vence pronto", "%d lotes vencen pronto", "Úsalos primero o planifica su salida"},
            {"below_min", "stock_low", "%d producto bajo el mínimo", "%d productos bajo el mínimo", "Revisa por sucursal y consultorio"},
            {"reorder", "stock_reorder", "%d producto en punto de reorden", "%d productos en punto de reorden", "Es momento de pedir o reabastecer"},
    };

    @Transactional
    public List<Notification> list(@Nullable Long userId, Set<String> permisos) {
        return list(userId, permisos, Instant.now());
    }

    List<Notification> list(@Nullable Long userId, Set<String> permisos, Instant ahora) {
        Long companyId = tenant.getCompanyId();
        LocalDate hoy = ahora.atZone(ZONA).toLocalDate();
        AvisosRules.Config config = config(companyId);
        List<String> modulos = subscriptions.modules(companyId);
        Instant reciente = hoy.minusDays(config.diasRecientes()).atStartOfDay(ZONA).toInstant();

        // Lo que no le toca a esta persona ni se consulta.
        Map<String, Supplier<List<Notification>>> fuentes = new HashMap<>();
        fuentes.put("auth_pending", () -> porAutorizar(userId, hoy));
        fuentes.put("auth_resolved", () -> autorizadas(userId, reciente));
        fuentes.put("followup_worse", () -> pacientesPeor(companyId, hoy));
        fuentes.put("cash_open", () -> cajasSinCerrar(companyId, hoy));
        fuentes.put("cash_difference", () -> cierresConDiferencia(companyId, reciente, config.minimoCaja(), hoy));
        fuentes.put("quote_new", () -> prospectos(companyId, hoy));
        fuentes.put("quote_change", () -> cambiosPedidos(companyId, hoy));
        fuentes.put("quote_decision", () -> decisiones(companyId, reciente));
        fuentes.put("quote_expiring", () -> cotizacionesPorVencer(companyId, hoy, config.diasCotizacion()));
        fuentes.put("project_cost", () -> costoDeProyectos(companyId, ahora, config.pctProyecto(), hoy));
        fuentes.put("project_late", () -> proyectosAtrasados(companyId, hoy));
        fuentes.put("appointment_new", () -> citasPorConfirmar(companyId, ahora, hoy));
        fuentes.put("appointment_reminder", () -> recordatoriosFallidos(companyId, ahora, hoy));
        fuentes.put("followup_overdue", () -> controlesVencidos(companyId, hoy));
        fuentes.put("package_expiring", () -> paquetesPorVencer(companyId, hoy, config.diasPaquete()));
        fuentes.put("credit_note_fel", () -> notasSinFel(companyId, ahora, hoy));
        fuentes.put("fel_rejected", () -> facturasRechazadas(companyId, hoy));
        fuentes.put("fel_pending", () -> sinFel(companyId, ahora, hoy));
        fuentes.put("payable_overdue", () -> facturasVencidas(companyId, hoy));
        fuentes.put("payable_due", () -> facturasPorVencer(companyId, hoy, config.diasPago()));
        fuentes.put("receivable_overdue", this::cobrosVencidos);
        fuentes.put("purchase_pending", () -> ordenesAbiertas(companyId, hoy));
        fuentes.put("transfer_transit", () -> trasladosSinRecibir(companyId, hoy));
        fuentes.put("count_open", () -> conteosSinCerrar(companyId, hoy));
        fuentes.put("count_difference", () -> conteosConDiferencia(companyId, reciente, hoy));
        fuentes.put("budget_execution", () -> presupuesto(companyId, ahora, config.pctPresupuesto(), hoy));
        fuentes.put("bank_unreconciled", () -> sinConciliar(companyId, hoy, config.diaConciliacion()));
        fuentes.put("bank_difference", () -> conciliacionesConDiferencia(companyId, hoy));
        fuentes.put("inventory", () -> inventario(hoy));

        List<Notification> out = new ArrayList<>();
        for (AvisosRules.Aviso a : AvisosRules.AVISOS) {
            if (AvisosRules.toca(a.id(), config, permisos, modulos)) out.addAll(fuentes.get(a.id()).get());
        }
        return out;
    }

    private AvisosRules.Config config(Long companyId) {
        Map<String, String> valores = new HashMap<>();
        settings.findByCompanyId(companyId).forEach(s -> valores.put(s.getSettingKey(), s.getSettingValue()));
        return AvisosRules.config(valores);
    }

    // ── Autorizaciones ───────────────────────────────────────────────────

    private List<Notification> porAutorizar(Long userId, LocalDate hoy) {
        List<Notification> l = authorizations.pendientesPara(userId).stream().map(r -> {
            Map<String, Object> p = params("kind", r.typeName(), "name", r.requestedByName(), "amount", r.amount(),
                    "currency", r.currency());
            return new Notification("auth_pending-" + r.id(), "auth_pending", "Por autorizar: " + r.typeName(),
                    unir("Pide " + o(r.requestedByName()), r.amount() == null ? null : money(r.amount(), r.currency())),
                    "authorizations", r.createdAt(), null, p);
        }).toList();
        return agrupar(l, "auth_pending", "%d solicitudes por autorizar", "authorizations", hoy);
    }

    private List<Notification> autorizadas(Long userId, Instant desde) {
        return authorizations.resueltasPara(userId, desde).stream().map(r -> {
            boolean si = "approved".equals(r.status());
            AuthorizationDtos.StepResponse paso = r.steps() == null || r.steps().isEmpty() ? null : r.steps().get(r.steps().size() - 1);
            String quien = paso == null ? null : paso.approverName();
            String motivo = paso == null ? null : paso.comment();
            String tipo = si ? "auth_approved" : "auth_rejected";
            return new Notification(tipo + "-" + r.id(), tipo,
                    (si ? "Autorización aprobada: " : "Autorización rechazada: ") + r.typeName(),
                    unir("Por " + o(quien), motivo), "authorizations", r.resolvedAt(), null,
                    params("kind", r.typeName(), "name", quien, "comment", motivo));
        }).toList();
    }

    // ── Caja ─────────────────────────────────────────────────────────────

    private List<Notification> cajasSinCerrar(Long companyId, LocalDate hoy) {
        // El id lleva el día: mientras siga abierta, cada día vuelve a salir.
        List<Notification> l = avisos.cajasSinCerrar(companyId, hoy).stream()
                .map(r -> new Notification("cash_open-" + r.getId() + "-" + hoy, "cash_open", "Caja sin cerrar: " + caja(r),
                        unir(cajero(r), "abierta el " + DIA.format(r.getBusinessDate())), "cash", null, r.getBusinessDate(),
                        params("place", caja(r), "name", cajero(r), "date", r.getBusinessDate()))).toList();
        return agrupar(l, "cash_open", "%d cajas sin cerrar de días anteriores", "cash", hoy);
    }

    private List<Notification> cierresConDiferencia(Long companyId, Instant desde, BigDecimal minimo, LocalDate hoy) {
        List<Notification> l = avisos.cierresConDiferencia(companyId, desde, minimo).stream().map(r -> {
            boolean falta = r.getDifference().signum() < 0;
            BigDecimal monto = r.getDifference().abs();
            String tipo = falta ? "cash_short" : "cash_over";
            return new Notification(tipo + "-" + r.getId(), tipo,
                    (falta ? "Faltante en caja: " : "Sobrante en caja: ") + caja(r), unir(money(monto), cajero(r)),
                    "cash", r.getClosedAt(), null, params("place", caja(r), "name", cajero(r), "amount", monto));
        }).toList();
        return agrupar(l, "cash_difference", "%d cierres de caja con diferencia", "cash", hoy);
    }

    private static String caja(CashRegister r) {
        String punto = r.getCashPoint() == null ? null : r.getCashPoint().getName();
        String sucursal = r.getBranch() == null ? null : r.getBranch().getName();
        String s = unir(punto, sucursal);
        return s.isEmpty() ? "#" + r.getId() : s;
    }

    private static @Nullable String cajero(CashRegister r) {
        return r.getUser() == null ? null : r.getUser().getName();
    }

    // ── Cotizaciones ─────────────────────────────────────────────────────

    private List<Notification> prospectos(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.prospectos(companyId).stream()
                .map(q -> deCotizacion(q, "quote_new", "Prospecto nuevo: " + o(q.getClientName()), q.getCreatedAt())).toList();
        return agrupar(l, "quote_new", "%d prospectos nuevos por atender", "quotes", hoy);
    }

    private List<Notification> cambiosPedidos(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.cambiosPedidos(companyId).stream().map(r -> {
            long n = ((Number) r[3]).longValue();
            // Con el último cambio en el id: si pide otro, vuelve a salir.
            return new Notification("quote_change-" + r[0] + "-" + r[4], "quote_change", "Cambio pedido en " + r[1],
                    unir((String) r[2], n == 1 ? "1 cambio por resolver" : n + " cambios por resolver"), "quotes",
                    (Instant) r[5], null, params("doc", r[1], "name", r[2], "count", n));
        }).toList();
        return agrupar(l, "quote_change", "%d cotizaciones con cambios por resolver", "quotes", hoy);
    }

    private List<Notification> decisiones(Long companyId, Instant desde) {
        return avisos.decididasPorCliente(companyId, desde).stream().map(q -> {
            boolean si = "aprobada".equals(q.getStatus());
            return deCotizacion(q, si ? "quote_approved" : "quote_rejected",
                    (si ? "El cliente aprobó " : "El cliente rechazó ") + q.getDocNumber(), q.getClientDecidedAt());
        }).toList();
    }

    private static Notification deCotizacion(Quote q, String tipo, String titulo, Instant cuando) {
        return new Notification(tipo + "-" + q.getId(), tipo, titulo,
                unir("quote_new".equals(tipo) ? q.getDocNumber() : q.getClientName(), money(q.getTotal())), "quotes", cuando, null,
                params("doc", q.getDocNumber(), "name", q.getClientName(), "amount", q.getTotal()));
    }

    private List<Notification> cotizacionesPorVencer(Long companyId, LocalDate hoy, int dias) {
        List<Notification> l = avisos.porVencer(companyId, hoy, hoy.plusDays(dias)).stream()
                .map(q -> new Notification("quote_expiring-" + q.getId() + "-" + q.getValidUntil(), "quote_expiring",
                        "Por vencer: " + q.getDocNumber(), unir(q.getClientName(), "vence el " + DIA.format(q.getValidUntil())),
                        "quotes", null, q.getValidUntil(),
                        params("doc", q.getDocNumber(), "name", q.getClientName(), "date", q.getValidUntil()))).toList();
        return agrupar(l, "quote_expiring", "%d cotizaciones enviadas por vencer", "quotes", hoy);
    }

    // ── Proyectos y presupuesto ──────────────────────────────────────────

    private record Guardado<T>(Instant desde, List<T> datos) {}

    private final Map<Long, Guardado<ProjectDtos.CostProgress>> costos = new ConcurrentHashMap<>();
    private final Map<Long, Guardado<BudgetDtos.Execution>> gastos = new ConcurrentHashMap<>();

    private static <T> List<T> vigente(Map<Long, Guardado<T>> guardados, Long companyId, Instant ahora, Supplier<List<T>> calcular) {
        Guardado<T> g = guardados.get(companyId);
        if (g == null || ahora.isAfter(g.desde().plus(VIGENCIA))) {
            g = new Guardado<>(ahora, calcular.get());
            guardados.put(companyId, g);
        }
        return g.datos();
    }

    private List<Notification> costoDeProyectos(Long companyId, Instant ahora, int desde, LocalDate hoy) {
        List<Notification> l = new ArrayList<>();
        for (ProjectDtos.CostProgress p : vigente(costos, companyId, ahora, projects::costProgress)) {
            int pct = porcentaje(p.executed(), p.contracted());
            if (pct < desde) continue;
            String tipo = pct >= 100 ? "project_over" : "project_near";
            l.add(new Notification(tipo + "-" + p.id(), tipo, "Costo al " + pct + " % de lo contratado: " + p.code(),
                    unir(p.name(), money(p.executed(), p.currency()) + " de " + money(p.contracted(), p.currency())), "projects", null, null,
                    params("doc", p.code(), "name", p.name(), "pct", pct, "amount", p.executed(), "total", p.contracted(),
                            "currency", p.currency())));
        }
        return agrupar(l, "project_cost", "%d proyectos cerca o por encima de lo contratado", "projects", hoy);
    }

    private List<Notification> proyectosAtrasados(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.proyectosAtrasados(companyId, hoy).stream()
                .map(r -> new Notification("project_late-" + r[0] + "-" + r[3], "project_late", "Proyecto atrasado: " + r[1],
                        unir((String) r[2], "debía terminar el " + DIA.format((LocalDate) r[3])), "projects", null, (LocalDate) r[3],
                        params("doc", r[1], "name", r[2], "date", r[3]))).toList();
        return agrupar(l, "project_late", "%d proyectos pasaron su fecha de fin", "projects", hoy);
    }

    /** Lo gastado en el año contra lo presupuestado para el año, por departamento. */
    private List<Notification> presupuesto(Long companyId, Instant ahora, int desde, LocalDate hoy) {
        List<Notification> l = new ArrayList<>();
        for (BudgetDtos.Execution g : vigente(gastos, companyId, ahora, () -> budgets.expensesByDepartment(hoy.getYear()))) {
            if (g.budgeted().signum() <= 0) continue;
            int pct = porcentaje(g.actual(), g.budgeted());
            if (pct < desde) continue;
            String tipo = pct >= 100 ? "budget_over" : "budget_near";
            l.add(new Notification(tipo + "-" + g.budgetId() + "-" + g.department(), tipo,
                    g.department() + ": " + pct + " % del presupuesto " + hoy.getYear(),
                    money(g.actual()) + " de " + money(g.budgeted()), "presupuestos", null, null,
                    params("place", g.department(), "pct", pct, "year", hoy.getYear(), "amount", g.actual(), "total", g.budgeted())));
        }
        return agrupar(l, "budget_execution", "%d departamentos cerca o por encima de su presupuesto", "presupuestos", hoy);
    }

    /** Hacia abajo: 99.6 % todavía no es 100 %. */
    private static int porcentaje(BigDecimal parte, BigDecimal total) {
        return parte.multiply(new BigDecimal("100")).divide(total, 0, RoundingMode.FLOOR).intValue();
    }

    // ── Bancos ───────────────────────────────────────────────────────────

    private List<Notification> sinConciliar(Long companyId, LocalDate hoy, int desdeElDia) {
        if (hoy.getDayOfMonth() < desdeElDia) return List.of();
        LocalDate inicioMes = hoy.withDayOfMonth(1);
        // Un estado de cuenta con fecha de los últimos días del mes ya lo cubre.
        LocalDate corte = inicioMes.minusDays(MARGEN_CORTE);
        YearMonth mes = YearMonth.from(inicioMes.minusDays(1));
        List<Notification> l = avisos.cuentasSinConciliar(companyId, corte, inicioMes.atStartOfDay(ZONA).toInstant()).stream()
                .map(r -> new Notification("bank_unreconciled-" + r[0] + "-" + mes, "bank_unreconciled",
                        "Sin conciliar " + MES.format(mes) + ": " + cuenta(r),
                        r[3] == null ? "Nunca se ha conciliado" : "Última conciliación: " + DIA.format((LocalDate) r[3]),
                        "bankrec", null, null, params("place", cuenta(r), "month", mes.toString(), "date", r[3]))).toList();
        return agrupar(l, "bank_unreconciled", "%d cuentas bancarias sin conciliar", "bankrec", hoy);
    }

    private List<Notification> conciliacionesConDiferencia(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.conciliacionesConDiferencia(companyId).stream().map(r -> {
            BigDecimal monto = ((BigDecimal) r[4]).abs();
            return new Notification("bank_difference-" + r[0], "bank_difference", "Conciliación con diferencia: " + cuenta(r),
                    unir(money(monto, (String) r[3]), "estado de cuenta del " + DIA.format((LocalDate) r[5])), "bankrec",
                    (Instant) r[6], null, params("place", cuenta(r), "amount", monto, "currency", r[3], "date", r[5]));
        }).toList();
        return agrupar(l, "bank_difference", "%d conciliaciones con diferencia", "bankrec", hoy);
    }

    /** Banco y alias de una fila (posiciones 1 y 2). El número de cuenta no viaja. */
    private static String cuenta(Object[] r) {
        return unir((String) r[1], (String) r[2]);
    }

    // ── Devoluciones, traslados y conteos ────────────────────────────────

    private List<Notification> notasSinFel(Long companyId, Instant ahora, LocalDate hoy) {
        List<Notification> l = avisos.notasSinFel(companyId, ahora.minus(NavCounterService.EN_CAMINO)).stream()
                .map(r -> new Notification("credit_note_fel-" + r[0], "credit_note_fel", "Nota de crédito sin FEL: " + r[1],
                        unir((String) r[2], money((BigDecimal) r[3]), (String) r[4]), "returns", (Instant) r[5], null,
                        params("doc", r[1], "name", r[2], "amount", r[3], "comment", r[4]))).toList();
        return agrupar(l, "credit_note_fel", "%d notas de crédito sin FEL", "returns", hoy);
    }

    private List<Notification> trasladosSinRecibir(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.trasladosEnTransito(companyId).stream().map(r -> {
            String ruta = o((String) r[2]) + " → " + o((String) r[3]);
            return new Notification("transfer_transit-" + r[0], "transfer_transit", "Traslado sin recibir: " + r[1], ruta,
                    "transfers", (Instant) r[5], (LocalDate) r[4], params("doc", r[1], "place", ruta));
        }).toList();
        return agrupar(l, "transfer_transit", "%d traslados sin recibir", "transfers", hoy);
    }

    private List<Notification> conteosSinCerrar(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.conteosSinCerrar(companyId, hoy).stream()
                .map(r -> new Notification("count_open-" + r[0], "count_open", "Conteo sin cerrar: " + r[1],
                        unir((String) r[2], "del " + DIA.format((LocalDate) r[3])), "stockcount", null, (LocalDate) r[3],
                        params("doc", r[1], "place", r[2], "date", r[3]))).toList();
        return agrupar(l, "count_open", "%d conteos físicos sin cerrar", "stockcount", hoy);
    }

    private List<Notification> conteosConDiferencia(Long companyId, Instant desde, LocalDate hoy) {
        List<Notification> l = avisos.conteosConDiferencia(companyId, desde).stream().map(r -> {
            long n = ((Number) r[3]).longValue();
            return new Notification("count_difference-" + r[0], "count_difference", "Conteo con diferencias: " + r[1],
                    unir((String) r[2], n == 1 ? "1 producto ajustado" : n + " productos ajustados"), "stockcount", (Instant) r[4], null,
                    params("doc", r[1], "place", r[2], "count", n));
        }).toList();
        return agrupar(l, "count_difference", "%d conteos cerrados con diferencias", "stockcount", hoy);
    }

    // ── Salud: cantidades o número de expediente, sin nombres de pacientes ──

    private List<Notification> paquetesPorVencer(Long companyId, LocalDate hoy, int dias) {
        List<Notification> l = avisos.paquetesPorVencer(companyId, hoy, hoy.plusDays(dias)).stream().map(r -> {
            long n = ((Number) r[3]).longValue();
            return new Notification("package_expiring-" + r[0] + "-" + r[4], "package_expiring", "Paquete por vencer: " + r[1],
                    unir("Expediente " + r[2], n == 1 ? "queda 1 sesión" : "quedan " + n + " sesiones",
                            "vence el " + DIA.format((LocalDate) r[4])), "salud_billing", null, (LocalDate) r[4],
                    params("place", r[1], "doc", r[2], "count", n, "date", r[4]));
        }).toList();
        return agrupar(l, "package_expiring", "%d paquetes de sesiones por vencer", "salud_billing", hoy);
    }

    private List<Notification> citasPorConfirmar(Long companyId, Instant ahora, LocalDate hoy) {
        Object[] r = avisos.citasPorConfirmar(companyId, ahora).get(0);
        return conteo((Number) r[0], "appointment_new", "%d cita por confirmar", "%d citas por confirmar",
                "La próxima: " + hora((Instant) r[1]), "agenda", (Instant) r[2], null, hoy, "at", r[1]);
    }

    private List<Notification> recordatoriosFallidos(Long companyId, Instant ahora, LocalDate hoy) {
        Object[] r = avisos.recordatoriosFallidos(companyId, ahora).get(0);
        return conteo((Number) r[0], "appointment_reminder", "%d recordatorio de cita no salió", "%d recordatorios de cita no salieron",
                "Llama al paciente. La próxima: " + hora((Instant) r[1]), "agenda", null, null, hoy, "at", r[1]);
    }

    private List<Notification> pacientesPeor(Long companyId, LocalDate hoy) {
        Object[] r = avisos.pacientesPeor(companyId).get(0);
        return conteo((Number) r[0], "followup_worse", "%d paciente respondió que sigue peor", "%d pacientes respondieron que siguen peor",
                "Agenda su control en Seguimiento", "salud_followup", (Instant) r[1], null, hoy);
    }

    private List<Notification> controlesVencidos(Long companyId, LocalDate hoy) {
        Object[] r = avisos.controlesVencidos(companyId, hoy).get(0);
        LocalDate desde = (LocalDate) r[1];
        return conteo((Number) r[0], "followup_overdue", "%d control vencido sin agendar", "%d controles vencidos sin agendar",
                desde == null ? "" : "El más antiguo: " + DIA.format(desde), "salud_followup", null, desde, hoy, "date", desde);
    }

    // ── Facturación, pagos, cobros y compras ─────────────────────────────

    /** Una factura rechazada no se arregla sola: cada una se avisa con su motivo. */
    private List<Notification> facturasRechazadas(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.facturasRechazadas(companyId).stream()
                .map(r -> new Notification("fel_rejected-" + r[0], "fel_rejected", "La SAT rechazó la factura " + r[1],
                        unir((String) r[4], (String) r[2], money((BigDecimal) r[3])), "billing", (Instant) r[5], null,
                        params("doc", r[1], "name", r[2], "amount", r[3], "comment", r[4]))).toList();
        return agrupar(l, "fel_rejected", "%d facturas rechazadas por la SAT", "billing", hoy);
    }

    private List<Notification> sinFel(Long companyId, Instant ahora, LocalDate hoy) {
        // Las rechazadas ya se avisan una por una.
        long sinFel = contadores.ventasSinFel(companyId, ahora.minus(NavCounterService.EN_CAMINO)) - avisos.facturasRechazadas(companyId).size();
        return conteo(sinFel, "fel_pending", "%d venta sin FEL certificada", "%d ventas sin FEL certificada",
                "Certifícalas en Facturación", "billing", null, null, hoy);
    }

    private List<Notification> facturasVencidas(Long companyId, LocalDate hoy) {
        List<Notification> l = avisos.facturasPorPagar(companyId, hoy.minusDays(1)).stream()
                .map(i -> dePago(i, "payable_overdue", "Pago vencido: ", "venció el ")).toList();
        return agrupar(l, "payable_overdue", "%d facturas de proveedor vencidas", "cxp", hoy);
    }

    private List<Notification> facturasPorVencer(Long companyId, LocalDate hoy, int dias) {
        List<Notification> l = avisos.facturasPorPagar(companyId, hoy.plusDays(dias)).stream()
                .filter(i -> !i.getDueDate().isBefore(hoy))
                .map(i -> dePago(i, "payable_due", "Pago por vencer: ", "vence el ")).toList();
        return agrupar(l, "payable_due", "%d facturas de proveedor por vencer", "cxp", hoy);
    }

    private static Notification dePago(PurchaseInvoice i, String tipo, String titulo, String vence) {
        String proveedor = i.getSupplier() == null ? null : i.getSupplier().getName();
        BigDecimal saldo = bd(i.getAmount()).subtract(bd(i.getPaidAmount()));
        return new Notification(tipo + "-" + i.getId(), tipo, titulo + o(proveedor),
                unir(i.getDocNumber(), money(saldo), vence + DIA.format(i.getDueDate())), "cxp", null, i.getDueDate(),
                params("doc", i.getDocNumber(), "name", proveedor, "amount", saldo, "date", i.getDueDate()));
    }

    private List<Notification> cobrosVencidos() {
        List<Notification> out = new ArrayList<>();
        for (InvoiceRow inv : aging.aging().invoices()) {
            if (inv.daysOverdue() <= 0) continue;
            out.add(new Notification("cxc-" + inv.saleId(), "cxc", "Cobro vencido: " + inv.clientName(),
                    "Saldo " + money(inv.outstanding()) + " · " + inv.daysOverdue() + (inv.daysOverdue() == 1 ? " día vencido" : " días vencido"),
                    "cxc", null, inv.dueDate(),
                    params("name", inv.clientName(), "amount", inv.outstanding(), "count", inv.daysOverdue())));
        }
        return out;
    }

    private List<Notification> ordenesAbiertas(Long companyId, LocalDate hoy) {
        List<Notification> l = purchases.abiertas(companyId).stream().map(r -> {
            boolean parcial = "partial".equals(r[3]);
            String tipo = parcial ? "po_partial" : "po_pending";
            return new Notification("po-" + r[0] + (parcial ? "-partial" : ""), tipo,
                    (parcial ? "OC recibida a medias: " : "OC pendiente: ") + r[1],
                    r[2] == null ? "Sin proveedor" : "Proveedor " + r[2], "purchases", null, (LocalDate) r[4],
                    params("doc", r[1], "name", r[2]));
        }).toList();
        return agrupar(l, "po_pending", "%d órdenes de compra abiertas", "purchases", hoy);
    }

    /** Una línea por tipo de alerta, no una por producto; el detalle está en Inventario → Alertas. */
    private List<Notification> inventario(LocalDate hoy) {
        StockDtos.AlertReport r = inventoryAlerts.alerts();
        List<Notification> out = new ArrayList<>();
        for (String[] t : ALERTAS_INVENTARIO) {
            out.addAll(conteo(r.summary().getOrDefault(t[0], 0L), t[1], t[2], t[3], t[4], "inventory?tab=alertas", null, null, hoy));
        }
        return out;
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    /** Un aviso con la cantidad, o ninguno si es 0. El id lleva el día y la cantidad: si cambian, vuelve a salir. */
    private static List<Notification> conteo(Number cuantos, String tipo, String uno, String varios, String detalle, String ruta,
                                             @Nullable Instant cuando, @Nullable LocalDate dia, LocalDate hoy, Object... extra) {
        long n = cuantos == null ? 0 : cuantos.longValue();
        if (n <= 0) return List.of();
        Map<String, Object> p = params(extra);
        p.put("count", n);
        return List.of(new Notification(tipo + "-" + hoy + "-" + n, tipo, String.format(n == 1 ? uno : varios, n), detalle,
                ruta, cuando, dia, p));
    }

    /** Más de {@link #MAXIMO} iguales se resumen en uno (`many` le dice a la app qué texto usar). */
    static List<Notification> agrupar(List<Notification> l, String tipo, String varios, String ruta, LocalDate hoy) {
        if (l.size() <= MAXIMO) return l;
        return List.of(new Notification(tipo + "-many-" + hoy + "-" + l.size(), tipo, String.format(varios, l.size()),
                "Revisa el detalle en la pantalla", ruta, null, null, params("count", (long) l.size(), "many", true)));
    }

    /** Pares clave, valor; los nulos no viajan y las fechas van como texto ISO. */
    private static Map<String, Object> params(Object... pares) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i + 1 < pares.length; i += 2) {
            Object v = pares[i + 1];
            if (v == null) continue;
            m.put((String) pares[i], v instanceof Instant || v instanceof LocalDate ? v.toString() : v);
        }
        return m;
    }

    private static String unir(String... partes) {
        List<String> l = new ArrayList<>();
        for (String p : partes) if (p != null && !p.isBlank()) l.add(p);
        return String.join(" · ", l);
    }

    private static String o(@Nullable String v) {
        return v == null || v.isBlank() ? "—" : v;
    }

    private static String hora(@Nullable Instant v) {
        return v == null ? "—" : DIA_HORA.format(v.atZone(ZONA));
    }

    private static BigDecimal bd(@Nullable BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private static String money(@Nullable BigDecimal v) {
        return money(v, null);
    }

    private static String money(@Nullable BigDecimal v, @Nullable String moneda) {
        return (moneda == null || "GTQ".equals(moneda) ? "Q" : moneda) + " "
                + bd(v).setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
