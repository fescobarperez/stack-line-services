package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.dto.AccountAggregate;
import com.erp_maya.accounting.dto.AccountMonthAggregate;
import com.erp_maya.accounting.dto.AccountingReportDtos.BalanceSheet;
import com.erp_maya.accounting.dto.AccountingReportDtos.IncomeStatement;
import com.erp_maya.accounting.dto.AccountingReportDtos.StatementLine;
import com.erp_maya.accounting.dto.AccountingReportDtos.TrialBalance;
import com.erp_maya.accounting.dto.AccountingReportDtos.TrialBalanceRow;
import com.erp_maya.accounting.dto.LedgerDtos;
import com.erp_maya.accounting.dto.LedgerLineRow;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reportes contables derivados de las pólizas (journal_entry_lines): balance de
 * comprobación, mayor y estados financieros.
 *
 * Un período se toma por sus fechas, no por el período que guardó la póliza: así
 * la apertura, los movimientos y los saldos finales hablan de lo mismo y ninguna
 * póliza se queda fuera.
 */
@Singleton
public class AccountingReportService {

    static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");

    private static final LocalDate INICIO = LocalDate.of(1900, 1, 1);
    private static final LocalDate FIN = LocalDate.of(9999, 12, 31);

    private final JournalEntryLineRepository lines;
    private final AccountingPeriodRepository periods;
    private final AccountRepository accounts;
    private final TenantContext tenant;

    public AccountingReportService(JournalEntryLineRepository lines,
                                   AccountingPeriodRepository periods,
                                   AccountRepository accounts,
                                   TenantContext tenant) {
        this.lines = lines;
        this.periods = periods;
        this.accounts = accounts;
        this.tenant = tenant;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    // Saldo natural: cuenta acreedora → crédito − débito; deudora → débito − crédito.
    private static BigDecimal naturalBalance(AccountAggregate a) {
        BigDecimal debit = nz(a.debit());
        BigDecimal credit = nz(a.credit());
        return "credit".equals(a.normalBalance()) ? credit.subtract(debit) : debit.subtract(credit);
    }

    private AccountingPeriod period(Long periodId, Long companyId) {
        return periods.findByIdAndCompanyId(periodId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Período " + periodId + " no encontrado"));
    }

    /** Lo movido dentro del período, o todo si no se pide uno. */
    private List<AccountAggregate> movements(Long companyId, AccountingPeriod p) {
        return p == null ? lines.aggregateByAccount(companyId)
                : lines.aggregateByAccountBetween(companyId, p.getStartDate(), p.getEndDate());
    }

    @Transactional
    public TrialBalance trialBalance(Long periodId) {
        Long companyId = tenant.getCompanyId();
        List<AccountAggregate> aggs = movements(companyId, periodId == null ? null : period(periodId, companyId));
        List<TrialBalanceRow> rows = new ArrayList<>();
        BigDecimal totalDebit = BigDecimal.ZERO;
        BigDecimal totalCredit = BigDecimal.ZERO;
        for (AccountAggregate a : aggs) {
            BigDecimal debit = nz(a.debit());
            BigDecimal credit = nz(a.credit());
            rows.add(new TrialBalanceRow(a.accountId(), a.code(), a.name(), a.normalBalance(),
                    debit, credit, naturalBalance(a)));
            totalDebit = totalDebit.add(debit);
            totalCredit = totalCredit.add(credit);
        }
        return new TrialBalance(periodId, rows, totalDebit, totalCredit);
    }

    /**
     * Balance general al cierre del período: saldos acumulados desde siempre, no
     * solo lo movido en él. Las cuentas de resultados no se listan; su saldo entra
     * al capital como resultado, que es lo que hace cuadrar el balance.
     *
     * Con el ejercicio cerrado ese resultado ya está en su cuenta de capital: aquí
     * queda en cero y aparte se dice cuánto se trasladó.
     */
    @Transactional
    public BalanceSheet balanceSheet(Long periodId) {
        Long companyId = tenant.getCompanyId();
        AccountingPeriod p = periodId == null ? null : period(periodId, companyId);
        LocalDate asOf = p == null ? null : p.getEndDate();
        int year = (asOf != null ? asOf : LocalDate.now(GUATEMALA)).getYear();
        Map<Character, String> natures = classNatures(companyId);

        List<StatementLine> assets = new ArrayList<>();
        List<StatementLine> liabilities = new ArrayList<>();
        List<StatementLine> equity = new ArrayList<>();
        List<AccountAggregate> aggs = asOf == null ? lines.aggregateByAccount(companyId)
                : lines.aggregateByAccountBeforeDate(companyId, asOf.plusDays(1));
        for (AccountAggregate a : aggs) {
            StatementGroup group = group(a, natures);
            switch (group) {
                case ASSET -> assets.add(line(a, group));
                case LIABILITY -> liabilities.add(line(a, group));
                case EQUITY -> equity.add(line(a, group));
                case INCOME, EXPENSE -> { /* van como resultado, abajo */ }
            }
        }
        BigDecimal prior = netResult(lines.aggregateByAccountBeforeDate(companyId, LocalDate.of(year, 1, 1)), natures);
        BigDecimal transferred = netResult(lines.aggregateByClosing(companyId, LocalDate.of(year, 1, 1),
                asOf == null ? FIN : asOf, true), natures).negate();
        // El cierre también se lleva lo que hubiera pendiente de años anteriores.
        if (transferred.signum() != 0) prior = BigDecimal.ZERO;
        BigDecimal current = netResult(aggs, natures).subtract(prior);

        BigDecimal totalAssets = sum(assets);
        BigDecimal totalLiab = sum(liabilities);
        BigDecimal totalEquity = sum(equity).add(current).add(prior);
        return new BalanceSheet(periodId, asOf, year, assets, liabilities, equity, current, prior,
                transferred, totalAssets, totalLiab, totalEquity, totalLiab.add(totalEquity));
    }

    /** Los saldos de las cuentas de resultados a una fecha: lo que liquida el cierre del ejercicio. */
    @Transactional
    public List<AccountAggregate> resultBalances(LocalDate asOf) {
        Long companyId = tenant.getCompanyId();
        Map<Character, String> natures = classNatures(companyId);
        return lines.aggregateByAccountBeforeDate(companyId, asOf.plusDays(1)).stream()
                .filter(a -> group(a, natures).isResult())
                .filter(a -> nz(a.credit()).compareTo(nz(a.debit())) != 0)
                .toList();
    }

    @Transactional
    public IncomeStatement incomeStatement(Long periodId) {
        Long companyId = tenant.getCompanyId();
        Map<Character, String> natures = classNatures(companyId);
        List<StatementLine> income = new ArrayList<>();
        List<StatementLine> expenses = new ArrayList<>();
        AccountingPeriod p = periodId == null ? null : period(periodId, companyId);
        for (AccountAggregate a : lines.aggregateByClosing(companyId, p == null ? INICIO : p.getStartDate(),
                p == null ? FIN : p.getEndDate(), false)) {
            StatementGroup group = group(a, natures);
            if (group == StatementGroup.INCOME) income.add(line(a, group));
            if (group == StatementGroup.EXPENSE) expenses.add(line(a, group));
        }
        BigDecimal totalIncome = sum(income);
        BigDecimal totalExpenses = sum(expenses);
        return new IncomeStatement(periodId, income, expenses,
                totalIncome, totalExpenses, totalIncome.subtract(totalExpenses));
    }

    /**
     * Los costos y gastos que se cargaron a cada centro de costo entre dos fechas del
     * mismo año. Las ventas de un centro no son gasto y no entran.
     */
    @Transactional
    public Map<Long, BigDecimal> spendingByCostCenter(LocalDate desde, LocalDate hasta) {
        Long companyId = tenant.getCompanyId();
        List<AccountMonthAggregate> movidos = lines.aggregateByAccountAndMonth(companyId, desde, hasta).stream()
                .filter(m -> m.costCenterId() != null && !"draft".equals(m.status())).toList();
        if (movidos.isEmpty()) return Map.of();

        List<Account> plan = accounts.findByCompanyIdOrderByCode(companyId);
        Map<Character, String> natures = classNatures(plan);
        Map<Long, StatementGroup> grupos = new HashMap<>();
        for (Account a : plan) grupos.put(a.getId(), group(a.getCode(), natures));
        Map<Long, BigDecimal> gastado = new HashMap<>();
        for (AccountMonthAggregate m : movidos) {
            if (grupos.get(m.accountId()) != StatementGroup.EXPENSE) continue;
            gastado.merge(m.costCenterId(), StatementGroup.EXPENSE.amount(nz(m.debit()), nz(m.credit())), BigDecimal::add);
        }
        return gastado;
    }

    private Map<Character, String> classNatures(Long companyId) {
        return classNatures(accounts.findByCompanyIdOrderByCode(companyId));
    }

    /** La naturaleza de cada clase del catálogo (su cuenta de nivel 1). */
    private static Map<Character, String> classNatures(List<Account> plan) {
        Map<Character, String> natures = new HashMap<>();
        for (Account a : plan) {
            if (a.getCode() != null && a.getCode().length() == 1) {
                natures.put(a.getCode().charAt(0), a.getNormalBalance());
            }
        }
        return natures;
    }

    private static StatementGroup group(AccountAggregate a, Map<Character, String> natures) {
        return group(a.code(), natures);
    }

    private static StatementGroup group(String code, Map<Character, String> natures) {
        return StatementGroup.of(code, code == null || code.isEmpty() ? null : natures.get(code.charAt(0)));
    }

    private static StatementLine line(AccountAggregate a, StatementGroup group) {
        return new StatementLine(a.code(), a.name(), group.amount(nz(a.debit()), nz(a.credit())));
    }

    /** Ingresos menos costos y gastos: el crédito menos el débito de las cuentas de resultados. */
    private static BigDecimal netResult(List<AccountAggregate> aggs, Map<Character, String> natures) {
        return aggs.stream().filter(a -> group(a, natures).isResult())
                .map(a -> nz(a.credit()).subtract(nz(a.debit())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ── Mayor general ─────────────────────────────────────────────────────

    /** Balance de comprobación con apertura + movimientos del período + saldo final. */
    @Transactional
    public LedgerDtos.TrialBalance ledgerTrialBalance(Long periodId) {
        Long companyId = tenant.getCompanyId();
        AccountingPeriod p = periodId == null ? null : period(periodId, companyId);
        List<AccountAggregate> periodAggs = movements(companyId, p);
        List<AccountAggregate> beforeAggs = p == null ? List.of()
                : lines.aggregateByAccountBeforeDate(companyId, p.getStartDate());
        Map<Long, AccountAggregate> beforeByAcct = new LinkedHashMap<>();
        beforeAggs.forEach(a -> beforeByAcct.put(a.accountId(), a));
        Map<Long, AccountAggregate> periodByAcct = new LinkedHashMap<>();
        periodAggs.forEach(a -> periodByAcct.put(a.accountId(), a));

        // Unión de cuentas (con apertura y/o movimiento), ordenadas por código.
        Map<Long, AccountAggregate> byAcct = new LinkedHashMap<>(beforeByAcct);
        periodByAcct.forEach(byAcct::putIfAbsent);
        List<AccountAggregate> ordered = new ArrayList<>(byAcct.values());
        ordered.sort((a, b) -> a.code().compareTo(b.code()));

        List<LedgerDtos.TrialRow> rows = new ArrayList<>();
        BigDecimal tOpenDb = BigDecimal.ZERO, tOpenCr = BigDecimal.ZERO;
        BigDecimal tMovDb = BigDecimal.ZERO, tMovCr = BigDecimal.ZERO;
        BigDecimal tCloseDb = BigDecimal.ZERO, tCloseCr = BigDecimal.ZERO;
        for (AccountAggregate a : ordered) {
            AccountAggregate before = beforeByAcct.get(a.accountId());
            AccountAggregate period = periodByAcct.get(a.accountId());
            BigDecimal openingNet = before != null ? nz(before.debit()).subtract(nz(before.credit())) : BigDecimal.ZERO;
            BigDecimal periodDebit = period != null ? nz(period.debit()) : BigDecimal.ZERO;
            BigDecimal periodCredit = period != null ? nz(period.credit()) : BigDecimal.ZERO;
            BigDecimal closingNet = openingNet.add(periodDebit).subtract(periodCredit);

            BigDecimal openDb = openingNet.signum() > 0 ? openingNet : BigDecimal.ZERO;
            BigDecimal openCr = openingNet.signum() < 0 ? openingNet.negate() : BigDecimal.ZERO;
            BigDecimal closeDb = closingNet.signum() > 0 ? closingNet : BigDecimal.ZERO;
            BigDecimal closeCr = closingNet.signum() < 0 ? closingNet.negate() : BigDecimal.ZERO;

            rows.add(new LedgerDtos.TrialRow(a.accountId(), a.code(), a.name(),
                    openDb, openCr, periodDebit, periodCredit, closeDb, closeCr));
            tOpenDb = tOpenDb.add(openDb); tOpenCr = tOpenCr.add(openCr);
            tMovDb = tMovDb.add(periodDebit); tMovCr = tMovCr.add(periodCredit);
            tCloseDb = tCloseDb.add(closeDb); tCloseCr = tCloseCr.add(closeCr);
        }
        LedgerDtos.TrialRow totals = new LedgerDtos.TrialRow(null, null, "TOTALES",
                tOpenDb, tOpenCr, tMovDb, tMovCr, tCloseDb, tCloseCr);
        boolean balanced = tCloseDb.subtract(tCloseCr).abs().compareTo(new BigDecimal("0.01")) < 0;
        return new LedgerDtos.TrialBalance(periodId, rows, totals, balanced);
    }

    /** Mayor (movimientos con saldo corrido) de una cuenta, opcionalmente filtrado por período. */
    @Transactional
    public LedgerDtos.AccountLedger accountLedger(Long accountId, Long periodId) {
        Long companyId = tenant.getCompanyId();
        Account account = accounts.findByIdAndCompanyId(accountId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Cuenta " + accountId + " no encontrada"));

        AccountingPeriod p = periodId == null ? null : period(periodId, companyId);
        BigDecimal opening = BigDecimal.ZERO;
        if (p != null) {
            opening = lines.aggregateByAccountBeforeDate(companyId, p.getStartDate()).stream()
                    .filter(a -> a.accountId().equals(accountId))
                    .findFirst()
                    .map(a -> nz(a.debit()).subtract(nz(a.credit())))
                    .orElse(BigDecimal.ZERO);
        }

        BigDecimal running = opening;
        BigDecimal totalDebit = BigDecimal.ZERO, totalCredit = BigDecimal.ZERO;
        List<LedgerDtos.Movement> movements = new ArrayList<>();
        List<LedgerLineRow> rows = p == null ? lines.movementsForAccount(companyId, accountId)
                : lines.movementsForAccountBetween(companyId, accountId, p.getStartDate(), p.getEndDate());
        for (LedgerLineRow m : rows) {
            running = running.add(nz(m.debit())).subtract(nz(m.credit()));
            totalDebit = totalDebit.add(nz(m.debit()));
            totalCredit = totalCredit.add(nz(m.credit()));
            movements.add(new LedgerDtos.Movement(m.date(), m.reference(), m.description(),
                    m.debit(), m.credit(), running));
        }
        return new LedgerDtos.AccountLedger(accountId, account.getCode(), account.getName(),
                opening, movements, totalDebit, totalCredit, running);
    }

    private static BigDecimal sum(List<StatementLine> lines) {
        return lines.stream().map(StatementLine::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
