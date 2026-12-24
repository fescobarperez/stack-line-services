package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.dto.AccountAggregate;
import com.erp_maya.accounting.dto.AccountingReportDtos.BalanceSheet;
import com.erp_maya.accounting.dto.AccountingReportDtos.StatementLine;
import com.erp_maya.accounting.dto.LedgerLineRow;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Que el balance general cuadre, corte donde debe y que ninguna partida desaparezca de un mes. */
class AccountingReportServiceTest {

    private static final long EMPRESA = 7L;
    private static final long NOVIEMBRE = 12L;
    private static final long DICIEMBRE = 13L;
    private static final long ENERO = 14L;

    private record Linea(LocalDate fecha, Account cuenta, BigDecimal debe, BigDecimal haber, boolean cierre) {}

    private final List<Account> plan = new ArrayList<>();
    private final List<Linea> diario = new ArrayList<>();
    private final Map<Long, AccountingPeriod> periodos = Map.of(
            NOVIEMBRE, periodo("2026-11-01", "2026-11-30"),
            DICIEMBRE, periodo("2026-12-01", "2026-12-31"),
            ENERO, periodo("2027-01-01", "2027-01-31"));
    private final Map<String, Function<Object[], Object>> datos = new HashMap<>();
    private final AccountingReportService reportes = servicio();

    {
        cuenta("1", "debit");
        cuenta("2", "credit");
        cuenta("3", "credit");
        cuenta("4", "credit");
        cuenta("5", "debit");
        cuenta("6", "debit");
        cuenta("7", "credit");
        cuenta("110101", "debit");
        cuenta("120101", "debit");
        cuenta("120201", "credit");
        cuenta("210101", "credit");
        cuenta("310101", "credit");
        cuenta("410101", "credit");
        cuenta("410201", "debit");
        cuenta("520104", "debit");
        cuenta("610101", "debit");
        cuenta("710101", "credit");
    }

    // ── Balance general ──────────────────────────────────────────────────

    @Test
    void laDepreciacionAcumuladaRestaYElResultadoCuadraElBalance() {
        partida("2026-11-01", "110101", "310101", "10000");
        partida("2026-11-02", "120101", "210101", "3000");
        partida("2026-11-30", "520104", "120201", "250");
        partida("2026-12-05", "110101", "410101", "1000");
        partida("2026-12-06", "610101", "110101", "75");

        BalanceSheet b = reportes.balanceSheet(null);
        igual("-250", monto(b.assets(), "120201"));
        igual("13675", b.totalAssets());
        igual("3000", b.totalLiabilities());
        igual("675", b.currentYearResult().add(b.priorYearsResult()));
        igual("10675", b.totalEquity());
        igual("13675", b.totalLiabilitiesAndEquity());
    }

    @Test
    void elBalanceDeUnMesAcumulaLoAnteriorYNoIncluyeLoPosterior() {
        partida("2026-11-01", "110101", "310101", "10000");
        partida("2026-11-15", "520104", "120201", "250");
        partida("2026-12-31", "110101", "410101", "1000");
        partida("2027-01-01", "110101", "410101", "400");

        BalanceSheet nov = reportes.balanceSheet(NOVIEMBRE);
        igual("9750", nov.totalAssets());
        igual("-250", nov.currentYearResult());
        assertEquals(LocalDate.of(2026, 11, 30), nov.asOf());

        BalanceSheet dic = reportes.balanceSheet(DICIEMBRE);
        igual("10000", monto(dic.equity(), "310101"));
        igual("10750", dic.totalAssets());
        igual("750", dic.currentYearResult());
        igual("0", dic.priorYearsResult());
        igual("10750", dic.totalLiabilitiesAndEquity());
    }

    @Test
    void elResultadoDeUnAnioSinCerrarQuedaComoDeAniosAnteriores() {
        partida("2026-12-31", "110101", "410101", "1000");
        partida("2027-01-10", "110101", "410101", "400");

        BalanceSheet ene = reportes.balanceSheet(ENERO);
        assertEquals(2027, ene.fiscalYear());
        igual("400", ene.currentYearResult());
        igual("1000", ene.priorYearsResult());
        igual("1400", ene.totalLiabilitiesAndEquity());
    }

    @Test
    void siElResultadoYaSeTrasladoACapitalNoSeCuentaDosVeces() {
        partida("2026-12-05", "110101", "410101", "1000");
        partida("2026-12-31", "410101", "310101", "1000");

        BalanceSheet dic = reportes.balanceSheet(DICIEMBRE);
        igual("0", dic.currentYearResult());
        igual("1000", monto(dic.equity(), "310101"));
        igual("1000", dic.totalLiabilitiesAndEquity());
    }

    // ── Ejercicio cerrado ────────────────────────────────────────────────

    @Test
    void cerrarElEjercicioLlevaElResultadoAlCapitalYNoBorraElEstadoDeResultados() {
        partida("2026-11-10", "110101", "410101", "1000");
        partida("2026-12-10", "610101", "110101", "300");
        cierre("2026-12-31", "410101", "310101", "1000");
        cierre("2026-12-31", "310101", "610101", "300");

        BalanceSheet dic = reportes.balanceSheet(DICIEMBRE);
        igual("0", dic.currentYearResult());
        igual("0", dic.priorYearsResult());
        igual("700", dic.transferredResult());
        igual("700", monto(dic.equity(), "310101"));
        igual("700", dic.totalLiabilitiesAndEquity());

        // Los reportes de resultados siguen contando el año, sin el cierre.
        igual("-300", reportes.incomeStatement(DICIEMBRE).netIncome());
        igual("700", reportes.incomeStatement(null).netIncome());
        // El mes anterior no cambia: el cierre es de diciembre.
        igual("1000", reportes.balanceSheet(NOVIEMBRE).currentYearResult());
        igual("0", reportes.balanceSheet(NOVIEMBRE).transferredResult());
        // Y el año nuevo empieza de cero.
        partida("2027-01-10", "110101", "410101", "50");
        BalanceSheet ene = reportes.balanceSheet(ENERO);
        igual("50", ene.currentYearResult());
        igual("0", ene.priorYearsResult());
        igual("0", ene.transferredResult());
        igual("750", ene.totalLiabilitiesAndEquity());
        assertTrue(reportes.ledgerTrialBalance(DICIEMBRE).balanced());
    }

    @Test
    void elCierreTambienSeLlevaLoQueQuedoDeAniosAnteriores() {
        partida("2025-06-10", "110101", "410101", "400");
        partida("2026-06-10", "110101", "410101", "1000");
        assertEquals(1, reportes.resultBalances(LocalDate.of(2026, 12, 31)).size());
        cierre("2026-12-31", "410101", "310101", "1400");

        BalanceSheet dic = reportes.balanceSheet(DICIEMBRE);
        igual("0", dic.currentYearResult());
        igual("0", dic.priorYearsResult());
        igual("1400", dic.transferredResult());
        igual("1400", dic.totalLiabilitiesAndEquity());
        assertTrue(reportes.resultBalances(LocalDate.of(2026, 12, 31)).isEmpty());
    }

    // ── Estado de resultados ─────────────────────────────────────────────

    @Test
    void elEstadoDeResultadosIncluyeTodasLasClasesDeResultados() {
        partida("2026-12-01", "110101", "410101", "1000");
        partida("2026-12-02", "410201", "110101", "100");
        partida("2026-12-03", "520104", "120201", "250");
        partida("2026-12-04", "610101", "110101", "75");
        partida("2026-12-05", "110101", "710101", "20");
        partida("2026-11-05", "110101", "410101", "9999");

        var r = reportes.incomeStatement(DICIEMBRE);
        igual("-100", monto(r.income(), "410201"));
        igual("20", monto(r.income(), "710101"));
        igual("920", r.totalIncome());
        igual("75", monto(r.expenses(), "610101"));
        igual("325", r.totalExpenses());
        igual("595", r.netIncome());
    }

    @Test
    void elGrupoSaleDeLaClaseYSinElCatalogoSoloLaCuatroEsIngreso() {
        assertEquals(StatementGroup.ASSET, StatementGroup.of("120201", "debit"));
        assertEquals(StatementGroup.INCOME, StatementGroup.of("410101", null));
        assertEquals(StatementGroup.EXPENSE, StatementGroup.of("610101", null));
        assertEquals(StatementGroup.INCOME, StatementGroup.of("710101", "credit"));
        assertEquals(StatementGroup.EXPENSE, StatementGroup.of("", null));
    }

    // ── Mayor y balance de comprobación ──────────────────────────────────

    @Test
    void elMayorDeUnMesCierraConLoMismoQueElAcumuladoALaFecha() {
        partida("2026-11-30", "110101", "310101", "500");
        partida("2026-12-01", "110101", "410101", "100");
        partida("2026-12-31", "610101", "110101", "30");
        partida("2027-01-01", "110101", "410101", "7");

        var mayor = reportes.accountLedger(idDe("110101"), DICIEMBRE);
        igual("500", mayor.openingBalance());
        assertEquals(2, mayor.movements().size());
        igual("570", mayor.closingBalance());

        var comprobacion = reportes.ledgerTrialBalance(DICIEMBRE);
        assertTrue(comprobacion.balanced());
        igual("130", comprobacion.totals().periodDebit());
        igual("130", comprobacion.totals().periodCredit());
        igual("570", comprobacion.rows().stream().filter(f -> f.code().equals("110101")).findFirst().orElseThrow().closingDebit());
        igual("130", reportes.trialBalance(DICIEMBRE).totalDebit());
        igual("637", reportes.trialBalance(null).totalDebit());
    }

    @Test
    void unPeriodoQueNoExisteSeDice() {
        assertThrows(ResourceNotFoundException.class, () -> reportes.balanceSheet(99L));
        assertThrows(ResourceNotFoundException.class, () -> reportes.incomeStatement(99L));
        assertThrows(ResourceNotFoundException.class, () -> reportes.trialBalance(99L));
    }

    // ── Datos de prueba ──────────────────────────────────────────────────

    private void partida(String fecha, String debe, String haber, String monto) {
        partida(fecha, debe, haber, monto, false);
    }

    private void cierre(String fecha, String debe, String haber, String monto) {
        partida(fecha, debe, haber, monto, true);
    }

    private void partida(String fecha, String debe, String haber, String monto, boolean cierre) {
        diario.add(new Linea(LocalDate.parse(fecha), buscar(debe), new BigDecimal(monto), BigDecimal.ZERO, cierre));
        diario.add(new Linea(LocalDate.parse(fecha), buscar(haber), BigDecimal.ZERO, new BigDecimal(monto), cierre));
    }

    private void cuenta(String codigo, String naturaleza) {
        Account a = new Account();
        a.setId((long) plan.size() + 1);
        a.setCompanyId(EMPRESA);
        a.setCode(codigo);
        a.setName("Cuenta " + codigo);
        a.setNormalBalance(naturaleza);
        plan.add(a);
    }

    private Account buscar(String codigo) {
        return plan.stream().filter(a -> a.getCode().equals(codigo)).findFirst().orElseThrow();
    }

    private Long idDe(String codigo) {
        return buscar(codigo).getId();
    }

    private static AccountingPeriod periodo(String desde, String hasta) {
        AccountingPeriod p = new AccountingPeriod();
        p.setStartDate(LocalDate.parse(desde));
        p.setEndDate(LocalDate.parse(hasta));
        return p;
    }

    private static BigDecimal monto(List<StatementLine> lineas, String codigo) {
        return lineas.stream().filter(l -> l.code().equals(codigo)).findFirst().orElseThrow().amount();
    }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, new BigDecimal(esperado).compareTo(real), "esperaba " + esperado + " y fue " + real);
    }

    private List<AccountAggregate> sumar(Predicate<LocalDate> fechas) {
        return sumarLineas(l -> fechas.test(l.fecha()));
    }

    private List<AccountAggregate> sumarLineas(Predicate<Linea> cuales) {
        Map<Account, BigDecimal[]> sumas = new HashMap<>();
        diario.stream().filter(cuales).forEach(l -> sumas.merge(l.cuenta(),
                new BigDecimal[]{l.debe(), l.haber()}, (x, y) -> new BigDecimal[]{x[0].add(y[0]), x[1].add(y[1])}));
        return sumas.entrySet().stream()
                .map(e -> new AccountAggregate(e.getKey().getId(), e.getKey().getCode(), e.getKey().getName(),
                        e.getKey().getNormalBalance(), e.getValue()[0], e.getValue()[1]))
                .sorted(Comparator.comparing(AccountAggregate::code)).toList();
    }

    private List<LedgerLineRow> movimientos(Object cuentaId, Predicate<LocalDate> fechas) {
        return diario.stream().filter(l -> l.cuenta().getId().equals(cuentaId) && fechas.test(l.fecha()))
                .map(l -> new LedgerLineRow(l.fecha(), null, null, l.debe(), l.haber())).toList();
    }

    private static Predicate<LocalDate> entre(Object desde, Object hasta) {
        return f -> !f.isBefore((LocalDate) desde) && !f.isAfter((LocalDate) hasta);
    }

    private AccountingReportService servicio() {
        datos.put("aggregateByAccount", a -> sumar(f -> true));
        datos.put("aggregateByAccountBetween", a -> sumar(entre(a[1], a[2])));
        datos.put("aggregateByClosing", a -> sumarLineas(l -> entre(a[1], a[2]).test(l.fecha()) && l.cierre() == (boolean) a[3]));
        datos.put("aggregateByAccountBeforeDate", a -> sumar(f -> f.isBefore((LocalDate) a[1])));
        datos.put("movementsForAccountBetween", a -> movimientos(a[1], entre(a[2], a[3])));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(EMPRESA);
        return new AccountingReportService(repo(JournalEntryLineRepository.class),
                periodosRepo(), cuentasRepo(), tenant);
    }

    private AccountingPeriodRepository periodosRepo() {
        return falso(AccountingPeriodRepository.class, Map.of("findByIdAndCompanyId", a -> Optional.ofNullable(periodos.get(a[0]))));
    }

    private AccountRepository cuentasRepo() {
        return falso(AccountRepository.class, Map.of(
                "findByCompanyIdOrderByCode", a -> plan,
                "findByIdAndCompanyId", a -> plan.stream().filter(c -> c.getId().equals(a[0])).findFirst()));
    }

    private <T> T repo(Class<T> tipo) {
        return falso(tipo, datos);
    }

    /** Lo que no está en el mapa falla: un reporte solo lee lo que declara. */
    private static <T> T falso(Class<T> tipo, Map<String, Function<Object[], Object>> respuestas) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = respuestas.get(m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + m.getName());
            return f.apply(args);
        }));
    }
}
