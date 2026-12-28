package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.domain.JournalEntryLine;
import com.erp_maya.accounting.dto.AccountAggregate;
import com.erp_maya.accounting.dto.AccountingPeriodDtos;
import com.erp_maya.accounting.dto.AccountingPeriodDtos.Check;
import com.erp_maya.accounting.dto.JournalEntryDtos;
import com.erp_maya.accounting.dto.PeriodEntryCount;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.audit.domain.AuditLog;
import com.erp_maya.audit.repository.AuditLogRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Que lo cerrado no cambie, que se cierre en orden y que el año deje su resultado en el capital. */
class PeriodClosingServiceTest {

    private static final long EMPRESA = 7L;
    private static final long CONTADORA = 15L;

    private long ids = 100;
    private final List<AccountingPeriod> periodos = new ArrayList<>();
    private final List<JournalEntry> libro = new ArrayList<>();
    private final List<Account> plan = new ArrayList<>();
    private final Map<String, CompanySetting> ajustes = new HashMap<>();
    private final List<AuditLog> bitacora = new ArrayList<>();
    private final Map<String, List<String>> pendientes = new HashMap<>();
    /** Lo que otro usuario cerró después de que se leyó el período. */
    private Long cerradoMientrasTanto;

    {
        cuenta("1", "debit", false);
        cuenta("3", "credit", false);
        cuenta("4", "credit", false);
        cuenta("6", "debit", false);
        cuenta("110101", "debit", true);
        cuenta("310201", "credit", true);
        cuenta("410101", "credit", true);
        cuenta("610101", "debit", true);
        ajuste(cuenta("310201").getId().toString());
    }

    // ── El período lo decide la fecha ────────────────────────────────────

    @Test
    void ningunaPartidaEntraAUnMesCerradoPorSuFecha() {
        AccountingPeriod nov = periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "closed");
        AccountingPeriod dic = periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open");

        // Sin período, con el de otro mes y con el suyo: las tres se rechazan igual.
        for (Long pedido : new Long[]{null, dic.getId(), nov.getId()}) {
            String e = falla(() -> manual("2025-11-29", pedido));
            assertEquals("El período Noviembre 2025 está cerrado; no admite movimientos del 29/11/2025.", e);
        }
        assertTrue(libro.isEmpty());

        String otra = falla(() -> manual("2025-12-10", nov.getId()));
        assertTrue(otra.contains("es de Diciembre 2025"), otra);
        assertEquals(dic.getId(), manual("2025-12-10", null).periodId());
        assertEquals(dic.getId(), manual("2025-12-10", dic.getId()).periodId());
    }

    @Test
    void loAnteriorAUnCierreTambienEstaCerradoAunqueNoTengaPeriodo() {
        periodo("Septiembre 2025", "2025-09-01", "2025-09-30", "open");
        periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "closed");
        for (String fecha : List.of("2025-10-15", "2025-09-10")) {
            String e = falla(() -> guardia().openFor(LocalDate.parse(fecha), EMPRESA));
            assertTrue(e.startsWith("La contabilidad está cerrada hasta el 30/11/2025"), e);
        }
        assertEquals(2, periodos.size());
    }

    @Test
    void elMesQueFaltaSeCreaSinEncimarseConLosDemas() {
        periodo("Quincena", "2026-01-01", "2026-01-15", "open");
        periodo("Fin de enero", "2026-01-28", "2026-01-31", "open");
        AccountingPeriod p = guardia().openFor(LocalDate.parse("2026-01-20"), EMPRESA);
        assertEquals("Enero 2026", p.getName());
        assertEquals(LocalDate.parse("2026-01-16"), p.getStartDate());
        assertEquals(LocalDate.parse("2026-01-27"), p.getEndDate());

        AccountingPeriod feb = guardia().openFor(LocalDate.parse("2026-02-10"), EMPRESA);
        assertEquals(LocalDate.parse("2026-02-01"), feb.getStartDate());
        assertEquals(LocalDate.parse("2026-02-28"), feb.getEndDate());
        assertTrue(feb.open());
    }

    @Test
    void unaPartidaManualNoAbreSolaUnMesFuturo() {
        LocalDate lejos = LocalDate.now(PeriodGuard.GUATEMALA).plusYears(5);
        String e = falla(() -> manual(lejos.toString(), null));
        assertTrue(e.startsWith("No hay período contable para el "), e);
        assertTrue(periodos.isEmpty());
        // Una automática sí: un cheque a fecha del otro mes no puede detener el cobro.
        assertNotNull(guardia().openFor(lejos, EMPRESA));
        assertNotNull(manual(lejos.toString(), null));
    }

    @Test
    void siAlguienCierraMientrasSeAsientaLaPartidaNoEntra() {
        AccountingPeriod p = periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open");
        cerradoMientrasTanto = p.getId();
        assertTrue(falla(() -> manual("2025-12-10", null)).contains("está cerrado"));
    }

    @Test
    void laPartidaDeCierreNoSeEscribeAMano() {
        periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open");
        assertTrue(falla(() -> diario().create(new JournalEntryDtos.Request(null, LocalDate.parse("2025-12-10"), "closing",
                "x", null, null, lineas("10")))).contains("cierre del ejercicio"));
    }

    // ── Abrir períodos ───────────────────────────────────────────────────

    @Test
    void unPeriodoNuevoNoSeEncimaNiQuedaAntesDeLoCerradoNiCruzaElAnio() {
        periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "closed");
        periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open");
        assertTrue(falla(() -> crear("Fin de año", "2025-12-15", "2025-12-31")).contains("enciman con Diciembre 2025"));
        assertTrue(falla(() -> crear("Octubre 2025", "2025-10-01", "2025-10-31")).contains("cerrada hasta el 30/11/2025"));
        assertTrue(falla(() -> crear("Cruzado", "2026-12-15", "2027-01-14")).contains("31 de diciembre"));
        assertTrue(falla(() -> crear("Al revés", "2026-02-28", "2026-02-01")).contains("termina antes"));
        assertTrue(falla(() -> crear(" diciembre 2025 ", "2026-01-01", "2026-01-31")).contains("Ya existe"));

        var enero = crear(" Enero 2026 ", "2026-01-01", "2026-01-31");
        assertEquals("Enero 2026", enero.name());
        assertEquals("open", enero.status());
        assertFalse(enero.canClose(), "antes toca diciembre");
    }

    // ── Cerrar ───────────────────────────────────────────────────────────

    @Test
    void seCierraEnOrdenYNuncaUnMesEnCurso() {
        AccountingPeriod oct = periodo("Octubre 2025", "2025-10-01", "2025-10-31", "open");
        AccountingPeriod nov = periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "open");
        YearMonth mes = YearMonth.now(PeriodGuard.GUATEMALA);
        AccountingPeriod actual = periodo("En curso", mes.atDay(1).toString(), mes.atEndOfMonth().toString(), "open");

        assertTrue(falla(() -> cerrar(nov, true)).contains("antes hay que cerrar Octubre 2025"));
        String e = falla(() -> cerrar(actual, true));
        assertTrue(e.contains("nadie podría vender ni cobrar"), e);
        assertTrue(e.contains("Octubre 2025, Noviembre 2025"), e);

        var cerrado = cerrar(oct, false);
        assertEquals("closed", cerrado.status());
        assertEquals("Contadora", cerrado.closedBy());
        assertNotNull(cerrado.closedAt());
        assertTrue(cerrado.canReopen());
        assertNull(revision(nov).yearClose());
        cerrar(nov, false);
        assertFalse(estado(oct).canReopen());
        assertTrue(estado(nov).canReopen());
        assertTrue(falla(() -> cerrar(nov, false)).contains("ya está cerrado"));
        assertEquals(List.of("Cerró Octubre 2025", "Cerró Noviembre 2025"),
                bitacora.stream().map(AuditLog::getDescription).toList());
    }

    @Test
    void loQueDescuadraBloqueaYLoPendienteSeConfirma() {
        AccountingPeriod nov = periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "open");
        pendientes.put("brokenEntries", List.of("#9"));
        pendientes.put("openShifts", List.of("CAJA-01 (28/11/2025)"));
        pendientes.put("salesWithoutEntry", List.of("F1", "F2", "F3", "F4", "F5", "F6"));

        var c = revision(nov);
        assertTrue(c.blocked());
        assertTrue(c.needsConfirmation());
        Check ventas = check(c, "sales_without_entry");
        assertEquals("warning", ventas.level());
        assertEquals(6, ventas.count());
        assertEquals(5, ventas.items().size());
        assertEquals("ok", check(c, "fel_pending").level());
        assertTrue(falla(() -> cerrar(nov, true)).contains("no cuadran (#9)"));

        pendientes.remove("brokenEntries");
        String e = falla(() -> cerrar(nov, false));
        assertTrue(e.contains("CAJA-01 (28/11/2025)") && e.contains("F5…"), e);
        assertTrue(nov.open());
        cerrar(nov, true);
        assertTrue(bitacora.get(0).getDescription().contains("Con pendientes: turnos de caja abiertos"));
    }

    // ── El ejercicio ─────────────────────────────────────────────────────

    @Test
    void cerrarDiciembreTrasladaElResultadoDelAnioYReabrirloLoDeshace() {
        periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "closed");
        asiento("2025-11-10", "110101", "410101", "1000");
        AccountingPeriod dic = periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open");
        asiento("2025-12-10", "610101", "110101", "300");
        cuenta("610101").setActive(false);   // suspendida: su saldo igual se liquida

        var y = revision(dic).yearClose();
        assertEquals(2025, y.year());
        igual("700", y.result());   // todo el año, no solo diciembre
        assertEquals("310201", y.accountCode());
        igual("-300", revision(dic).result());

        cerrar(dic, false);
        JournalEntry cierre = libro.get(libro.size() - 1);
        assertEquals("closing", cierre.getEntryType());
        assertEquals(LocalDate.parse("2025-12-31"), cierre.getEntryDate());
        assertEquals(dic.getId(), cierre.getSourceId());
        igual("0", saldo("410101"));
        igual("0", saldo("610101"));
        igual("-700", saldo("310201"));
        assertEquals("CIERRE-2025", cierre.getReference());
        assertTrue(bitacora.get(0).getDescription().contains("resultado Q 700"), bitacora.get(0).getDescription());

        var abierto = reabrir(dic, "Faltó una factura de luz");
        assertEquals("open", abierto.status());
        assertEquals("Faltó una factura de luz", abierto.reopenReason());
        assertEquals("Contadora", abierto.reopenedBy());
        igual("-1000", saldo("410101"));
        igual("0", saldo("310201"));
        JournalEntry reverso = libro.get(libro.size() - 1);
        assertEquals(cierre.getEntryDate(), reverso.getEntryDate());
        assertEquals("closing", reverso.getEntryType());
        assertNull(reverso.getSourceId());

        // Se corrige y se vuelve a cerrar con el resultado nuevo.
        cuenta("610101").setActive(true);
        asiento("2025-12-20", "610101", "110101", "50");
        cerrar(dic, false);
        igual("-650", saldo("310201"));
    }

    @Test
    void unaPerdidaSeCargaAlCapital() {
        AccountingPeriod dic = periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open");
        asiento("2025-12-10", "610101", "110101", "300");
        cerrar(dic, false);
        igual("300", saldo("310201"));
        igual("0", saldo("610101"));
    }

    @Test
    void sinCuentaDeCapitalNoCierraElAnioPeroUnAnioSinMovimientoSi() {
        AccountingPeriod dic = periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open");
        ajustes.clear();
        assertFalse(revision(dic).blocked());
        asiento("2025-12-10", "110101", "410101", "10");
        assertEquals("blocking", check(revision(dic), "result_account").level());
        assertTrue(falla(() -> cerrar(dic, true)).contains("falta elegir la cuenta de capital"));

        assertTrue(falla(() -> cierre().setResultAccount(cuenta("410101").getId())).contains("no es de capital"));
        assertTrue(falla(() -> cierre().setResultAccount(cuenta("3").getId())).contains("agrupa a otras"));
        cierre().setResultAccount(cuenta("310201").getId());
        cerrar(dic, false);
        igual("-10", saldo("310201"));
    }

    // ── Reabrir ──────────────────────────────────────────────────────────

    @Test
    void soloSeReabreElUltimoCerradoYConMotivo() {
        AccountingPeriod oct = periodo("Octubre 2025", "2025-10-01", "2025-10-31", "closed");
        AccountingPeriod nov = periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "closed");
        assertTrue(falla(() -> reabrir(oct, "Falta una compra")).startsWith("Primero reabre Noviembre 2025"));
        assertTrue(falla(() -> reabrir(nov, "  no ")).contains("motivo"));
        assertFalse(nov.open());
        reabrir(nov, "Falta una compra");
        assertTrue(falla(() -> reabrir(nov, "Falta una compra")).contains("ya está abierto"));
        reabrir(oct, "Falta una compra");
        assertEquals("period_reopened", bitacora.get(1).getAction());
    }

    // ── Atajos ───────────────────────────────────────────────────────────

    private AccountingPeriodDtos.Response cerrar(AccountingPeriod p, boolean acepta) {
        return cierre().close(p.getId(), acepta, CONTADORA);
    }

    private AccountingPeriodDtos.Response reabrir(AccountingPeriod p, String motivo) {
        return cierre().reopen(p.getId(), motivo, CONTADORA);
    }

    private AccountingPeriodDtos.Closing revision(AccountingPeriod p) {
        return cierre().preview(p.getId());
    }

    private AccountingPeriodDtos.Response estado(AccountingPeriod p) {
        return deps().periodos().get(p.getId());
    }

    private AccountingPeriodDtos.Response crear(String nombre, String desde, String hasta) {
        return deps().periodos().create(new AccountingPeriodDtos.Request(nombre, LocalDate.parse(desde), LocalDate.parse(hasta)));
    }

    private static Check check(AccountingPeriodDtos.Closing c, String code) {
        return c.checks().stream().filter(x -> x.code().equals(code)).findFirst().orElseThrow();
    }

    private JournalEntryDtos.Response manual(String fecha, Long periodId) {
        return diario().create(new JournalEntryDtos.Request(periodId, LocalDate.parse(fecha), "manual", "Prueba", null, null,
                lineas("10")));
    }

    private List<JournalEntryDtos.LineRequest> lineas(String monto) {
        return List.of(new JournalEntryDtos.LineRequest(cuenta("110101").getId(), new BigDecimal(monto), null, null, null),
                new JournalEntryDtos.LineRequest(cuenta("410101").getId(), null, new BigDecimal(monto), null, null));
    }

    /** Escribe directo en el libro, sin pasar por el candado: lo que ya existía. */
    private void asiento(String fecha, String debe, String haber, String monto) {
        JournalEntry e = new JournalEntry();
        e.setId(++ids);
        e.setCompanyId(EMPRESA);
        e.setEntryDate(LocalDate.parse(fecha));
        e.setEntryType("auto");
        e.setStatus("posted");
        e.addLine(linea(debe, monto, "0"));
        e.addLine(linea(haber, "0", monto));
        libro.add(e);
    }

    private JournalEntryLine linea(String cuenta, String debe, String haber) {
        JournalEntryLine l = new JournalEntryLine();
        l.setAccount(cuenta(cuenta));
        l.setDebit(new BigDecimal(debe));
        l.setCredit(new BigDecimal(haber));
        return l;
    }

    private BigDecimal saldo(String codigo) {
        return libro.stream().flatMap(e -> e.getLines().stream()).filter(l -> l.getAccount().getCode().equals(codigo))
                .map(l -> l.getDebit().subtract(l.getCredit())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private AccountingPeriod periodo(String nombre, String desde, String hasta, String estado) {
        AccountingPeriod p = new AccountingPeriod();
        p.setId(++ids);
        p.setCompanyId(EMPRESA);
        p.setName(nombre);
        p.setStartDate(LocalDate.parse(desde));
        p.setEndDate(LocalDate.parse(hasta));
        p.setStatus(estado);
        periodos.add(p);
        return p;
    }

    private void cuenta(String codigo, String naturaleza, boolean detalle) {
        Account a = new Account();
        a.setId(++ids);
        a.setCompanyId(EMPRESA);
        a.setCode(codigo);
        a.setName("Cuenta " + codigo);
        a.setNormalBalance(naturaleza);
        a.setAllowsEntries(detalle);
        plan.add(a);
    }

    private Account cuenta(String codigo) {
        return plan.stream().filter(a -> a.getCode().equals(codigo)).findFirst().orElseThrow();
    }

    private void ajuste(String valor) {
        CompanySetting s = new CompanySetting();
        s.setId(++ids);
        s.setCompanyId(EMPRESA);
        s.setSettingKey(DefaultPostingTemplates.RESULT_ACCOUNT_KEY);
        s.setSettingValue(valor);
        ajustes.put(s.getSettingKey(), s);
    }

    private static String falla(org.junit.jupiter.api.function.Executable e) {
        return assertThrows(IllegalStateException.class, e).getMessage();
    }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, new BigDecimal(esperado).compareTo(real), "esperaba " + esperado + " y fue " + real);
    }

    // ── Repositorios en memoria ──────────────────────────────────────────

    private record Deps(PeriodGuard guardia, AccountingPeriodService periodos, JournalEntryService diario,
                        PeriodClosingService cierre) {}

    private PeriodGuard guardia() { return deps().guardia(); }
    private JournalEntryService diario() { return deps().diario(); }
    private PeriodClosingService cierre() { return deps().cierre(); }

    private Deps deps() {
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(EMPRESA);
        User contadora = new User();
        contadora.setName("Contadora");

        Map<String, Function<Object[], Object>> per = new HashMap<>();
        per.put("findByCompanyIdOrderByStartDateDesc", a -> periodos.stream()
                .sorted(Comparator.comparing(AccountingPeriod::getStartDate).reversed()).toList());
        per.put("findByIdAndCompanyId", a -> periodos.stream().filter(p -> p.getId().equals(a[0])).findFirst());
        per.put("lockForEntry", a -> Optional.of(a[0].equals(cerradoMientrasTanto) ? "closed" : "open"));
        per.put("lockForClosing", a -> List.of());
        per.put("save", a -> {
            AccountingPeriod p = (AccountingPeriod) a[0];
            p.setId(++ids);
            periodos.add(p);
            return p;
        });
        per.put("update", a -> a[0]);
        per.put("flush", a -> null);
        for (String q : List.of("brokenEntries", "openShifts", "salesWithoutEntry", "paymentsWithoutEntry",
                "uncertifiedDocuments", "unreconciledBanks")) {
            per.put(q, a -> pendientes.getOrDefault(q, List.of()));
        }
        AccountingPeriodRepository periodRepo = falso(AccountingPeriodRepository.class, per);

        JournalEntryRepository entryRepo = falso(JournalEntryRepository.class, Map.of(
                "save", a -> {
                    JournalEntry e = (JournalEntry) a[0];
                    e.setId(++ids);
                    libro.add(e);
                    return e;
                },
                "update", a -> a[0],
                "findByCompanyIdAndSourceTypeAndSourceId", a -> libro.stream()
                        .filter(e -> a[1].equals(e.getSourceType()) && a[2].equals(e.getSourceId())).toList(),
                "countByPeriod", a -> libro.stream().filter(e -> e.getPeriod() != null)
                        .collect(Collectors.groupingBy(e -> e.getPeriod().getId(), Collectors.counting()))
                        .entrySet().stream().map(e -> new PeriodEntryCount(e.getKey(), e.getValue())).toList()));

        AccountRepository accountRepo = falso(AccountRepository.class, Map.of(
                "findByCompanyIdOrderByCode", a -> plan,
                "findById", a -> plan.stream().filter(c -> c.getId().equals(a[0])).findFirst(),
                "findByIdAndCompanyId", a -> plan.stream().filter(c -> c.getId().equals(a[0])).findFirst()));

        JournalEntryLineRepository lineRepo = falso(JournalEntryLineRepository.class, Map.of(
                "aggregateByAccountBeforeDate", a -> sumar(e -> e.getEntryDate().isBefore((LocalDate) a[1])),
                "aggregateByClosing", a -> sumar(e -> !e.getEntryDate().isBefore((LocalDate) a[1])
                        && !e.getEntryDate().isAfter((LocalDate) a[2]) && "closing".equals(e.getEntryType()) == (boolean) a[3])));

        CompanySettingRepository settingRepo = falso(CompanySettingRepository.class, Map.of(
                "findByCompanyIdAndSettingKey", a -> Optional.ofNullable(ajustes.get(a[1])),
                "save", a -> ajustes.put(((CompanySetting) a[0]).getSettingKey(), (CompanySetting) a[0]),
                "update", a -> a[0]));
        UserRepository userRepo = falso(UserRepository.class, Map.of("findByIdAndCompanyId",
                a -> Optional.of(contadora).filter(u -> a[0].equals(CONTADORA))));
        AuditLogRepository auditRepo = falso(AuditLogRepository.class, Map.of("save", a -> {
            bitacora.add((AuditLog) a[0]);
            return a[0];
        }));

        PeriodGuard guardia = new PeriodGuard(periodRepo);
        AccountingPeriodService lista = new AccountingPeriodService(periodRepo, entryRepo, userRepo, tenant);
        PostingService posting = new PostingService(entryRepo, accountRepo, guardia, settingRepo, null, tenant);
        AccountingReportService reportes = new AccountingReportService(lineRepo, periodRepo, accountRepo, tenant);
        return new Deps(guardia, lista, new JournalEntryService(entryRepo, accountRepo, null, guardia, posting, tenant),
                new PeriodClosingService(periodRepo, lista, reportes, posting, accountRepo, settingRepo, userRepo, auditRepo, tenant));
    }

    private List<AccountAggregate> sumar(Predicate<JournalEntry> cuales) {
        Map<Account, BigDecimal[]> sumas = new HashMap<>();
        libro.stream().filter(cuales).flatMap(e -> e.getLines().stream()).forEach(l -> sumas.merge(l.getAccount(),
                new BigDecimal[]{l.getDebit(), l.getCredit()}, (x, y) -> new BigDecimal[]{x[0].add(y[0]), x[1].add(y[1])}));
        return sumas.entrySet().stream().map(e -> new AccountAggregate(e.getKey().getId(), e.getKey().getCode(),
                e.getKey().getName(), e.getKey().getNormalBalance(), e.getValue()[0], e.getValue()[1])).toList();
    }

    /** Lo que no está en el mapa falla: cada servicio solo usa lo que declara. */
    private static <T> T falso(Class<T> tipo, Map<String, Function<Object[], Object>> respuestas) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = respuestas.get(m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + tipo.getSimpleName() + "." + m.getName());
            return f.apply(args);
        }));
    }
}
