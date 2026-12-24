package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.dto.AccountAggregate;
import com.erp_maya.accounting.dto.AccountingPeriodDtos;
import com.erp_maya.accounting.dto.AccountingPeriodDtos.Check;
import com.erp_maya.accounting.dto.AccountingPeriodDtos.Closing;
import com.erp_maya.accounting.dto.AccountingPeriodDtos.YearClose;
import com.erp_maya.accounting.dto.AccountingReportDtos.IncomeStatement;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.audit.domain.AuditLog;
import com.erp_maya.audit.repository.AuditLogRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * El cierre contable.
 *
 * Los períodos se cierran en orden y se reabren al revés: lo cerrado es siempre
 * «todo hasta tal fecha», y ningún mes abierto puede cambiar el saldo inicial de
 * uno cerrado. Antes de cerrar se revisa lo que suele quedar pendiente; lo que
 * dejaría mal la contabilidad bloquea y lo demás se confirma.
 *
 * El último período del año además cierra el ejercicio: una partida deja en cero
 * las cuentas de resultados y lleva la utilidad (o la pérdida) a la cuenta de
 * capital configurada. Al reabrirlo, esa partida se reversa con su misma fecha.
 */
@Singleton
public class PeriodClosingService {

    static final String OK = "ok";
    static final String WARNING = "warning";
    static final String BLOCKING = "blocking";

    /** Cuántos pendientes se nombran; el resto solo se cuenta. */
    private static final int NOMBRES = 5;

    private final AccountingPeriodRepository periods;
    private final AccountingPeriodService periodService;
    private final AccountingReportService reports;
    private final PostingService posting;
    private final AccountRepository accounts;
    private final CompanySettingRepository settings;
    private final UserRepository users;
    private final AuditLogRepository audit;
    private final TenantContext tenant;

    public PeriodClosingService(AccountingPeriodRepository periods, AccountingPeriodService periodService,
                                AccountingReportService reports, PostingService posting, AccountRepository accounts,
                                CompanySettingRepository settings, UserRepository users, AuditLogRepository audit,
                                TenantContext tenant) {
        this.periods = periods;
        this.periodService = periodService;
        this.reports = reports;
        this.posting = posting;
        this.accounts = accounts;
        this.settings = settings;
        this.users = users;
        this.audit = audit;
        this.tenant = tenant;
    }

    /** Lo que pasaría si se cerrara ahora. No escribe nada. */
    @Transactional
    public Closing preview(Long id) {
        return revisar(find(id));
    }

    @Transactional
    public AccountingPeriodDtos.Response close(Long id, boolean acceptWarnings, Long userId) {
        Long companyId = tenant.getCompanyId();
        periods.lockForClosing(companyId);
        AccountingPeriod p = find(id);
        if (!p.open()) throw new IllegalStateException("El período " + p.getName() + " ya está cerrado.");

        Closing c = revisar(p);
        if (c.blocked()) {
            throw new IllegalStateException("No se puede cerrar " + p.getName() + ": " + motivos(c.checks(), BLOCKING) + ".");
        }
        if (c.needsConfirmation() && !acceptWarnings) {
            throw new IllegalStateException(p.getName() + " tiene pendientes: " + motivos(c.checks(), WARNING)
                    + ". Revísalos o confirma que cierras así.");
        }

        // La partida va antes de cerrar: después el período ya no la admitiría.
        String nota = "";
        if (c.yearClose() != null) {
            var partida = posting.postClosing(p, reports.resultBalances(p.getEndDate()), c.yearClose().accountId());
            if (partida != null) nota = " y el ejercicio " + c.yearClose().year() + " (partida #" + partida.getId()
                    + ", resultado Q " + c.yearClose().result().toPlainString() + ")";
        }
        p.setStatus(AccountingPeriod.CLOSED);
        p.setClosedAt(Instant.now());
        p.setClosedBy(userId);
        periods.update(p);
        anotar(p, userId, "period_closed", "success", "Cerró " + p.getName() + nota
                + (c.needsConfirmation() ? ". Con pendientes: " + motivos(c.checks(), WARNING) : ""));
        return periodService.get(id);
    }

    @Transactional
    public AccountingPeriodDtos.Response reopen(Long id, String reason, Long userId) {
        Long companyId = tenant.getCompanyId();
        periods.lockForClosing(companyId);
        AccountingPeriod p = find(id);
        String motivo = reason == null ? "" : reason.trim();
        if (p.open()) throw new IllegalStateException("El período " + p.getName() + " ya está abierto.");

        AccountingPeriod ultimo = AccountingPeriodService.ultimoCerrado(periods.findByCompanyIdOrderByStartDateDesc(companyId));
        if (!p.equals(ultimo)) {
            throw new IllegalStateException("Primero reabre " + ultimo.getName()
                    + ": un cambio en " + p.getName() + " movería el saldo inicial de los meses que ya cerraste después.");
        }
        if (motivo.length() < 5) {
            throw new IllegalStateException("Escribe el motivo para reabrir (al menos 5 caracteres).");
        }
        if (motivo.length() > 500) motivo = motivo.substring(0, 500);

        p.setStatus(AccountingPeriod.OPEN);
        p.setReopenedAt(Instant.now());
        p.setReopenedBy(userId);
        p.setReopenReason(motivo);
        periods.update(p);
        periods.flush();   // antes de reversar: la partida exige el período abierto
        posting.reverseClosing(p, motivo);
        anotar(p, userId, "period_reopened", "warning", "Reabrió " + p.getName() + ": " + motivo);
        return periodService.get(id);
    }

    /** Elige la cuenta de capital que recibe el resultado del año. */
    @Transactional
    public void setResultAccount(Long accountId) {
        Long companyId = tenant.getCompanyId();
        Account a = accounts.findByIdAndCompanyId(accountId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Cuenta " + accountId + " no encontrada"));
        String problema = problema(a);
        if (problema != null) throw new IllegalStateException("La cuenta " + a.getCode() + " " + problema + ".");
        CompanySetting s = settings.findByCompanyIdAndSettingKey(companyId, DefaultPostingTemplates.RESULT_ACCOUNT_KEY)
                .orElseGet(() -> {
                    CompanySetting n = new CompanySetting();
                    n.setCompanyId(companyId);
                    n.setSettingKey(DefaultPostingTemplates.RESULT_ACCOUNT_KEY);
                    n.setCategory("accounting");
                    return n;
                });
        s.setSettingValue(String.valueOf(accountId));
        if (s.getId() == null) settings.save(s);
        else settings.update(s);
    }

    // ── Revisión ─────────────────────────────────────────────────────────

    private Closing revisar(AccountingPeriod p) {
        Long companyId = p.getCompanyId();
        LocalDate desde = p.getStartDate();
        LocalDate hasta = p.getEndDate();
        List<Check> checks = new ArrayList<>();

        boolean enCurso = !hasta.isBefore(LocalDate.now(PeriodGuard.GUATEMALA));
        checks.add(check("not_ended", BLOCKING, enCurso ? List.of(PeriodGuard.DIA.format(hasta)) : List.of()));
        checks.add(check("previous_open", BLOCKING, periods.findByCompanyIdOrderByStartDateDesc(companyId).stream()
                .filter(x -> x.open() && x.getEndDate().isBefore(desde)).map(AccountingPeriod::getName).toList().reversed()));
        checks.add(check("broken_entries", BLOCKING, periods.brokenEntries(companyId, desde, hasta)));

        YearClose ejercicio = p.closesYear() ? ejercicio(p) : null;
        if (ejercicio != null) {
            boolean falta = ejercicio.accountId() == null && ejercicio.result().signum() != 0;
            checks.add(check("result_account", BLOCKING, falta ? List.of(ejercicio.result().toPlainString()) : List.of()));
        }
        checks.add(check("open_shifts", WARNING, periods.openShifts(companyId, hasta)));
        checks.add(check("sales_without_entry", WARNING, periods.salesWithoutEntry(companyId, desde, hasta)));
        checks.add(check("payments_without_entry", WARNING, periods.paymentsWithoutEntry(companyId, desde, hasta)));
        checks.add(check("fel_pending", WARNING, periods.uncertifiedDocuments(companyId, desde, hasta)));
        checks.add(check("bank_unreconciled", WARNING, periods.unreconciledBanks(companyId, hasta)));

        IncomeStatement r = reports.incomeStatement(p.getId());
        return new Closing(p.getId(), p.getName(), checks,
                checks.stream().anyMatch(c -> c.level().equals(BLOCKING)),
                checks.stream().anyMatch(c -> c.level().equals(WARNING)),
                r.totalIncome(), r.totalExpenses(), r.netIncome(), ejercicio);
    }

    /** Lo que se trasladaría: todo el saldo de las cuentas de resultados, no solo el del último mes. */
    private YearClose ejercicio(AccountingPeriod p) {
        BigDecimal resultado = BigDecimal.ZERO;
        for (AccountAggregate a : reports.resultBalances(p.getEndDate())) {
            resultado = resultado.add(a.credit()).subtract(a.debit());
        }
        Optional<Account> cuenta = settings.findByCompanyIdAndSettingKey(p.getCompanyId(), DefaultPostingTemplates.RESULT_ACCOUNT_KEY)
                .map(CompanySetting::getSettingValue)
                .filter(v -> v.trim().matches("\\d+"))
                .flatMap(v -> accounts.findByIdAndCompanyId(Long.valueOf(v.trim()), p.getCompanyId()))
                .filter(a -> problema(a) == null);
        return new YearClose(p.getEndDate().getYear(), resultado, cuenta.map(Account::getId).orElse(null),
                cuenta.map(Account::getCode).orElse(null), cuenta.map(Account::getName).orElse(null));
    }

    /** Por qué una cuenta no puede recibir el resultado, o null si puede. */
    private static String problema(Account a) {
        if (a.getCode() == null || !a.getCode().startsWith("3")) return "no es de capital (clase 3)";
        if (Boolean.FALSE.equals(a.getAllowsEntries())) return "agrupa a otras; elige una de detalle";
        if (AccountStatusRules.suspendida(a)) return "está suspendida";
        return null;
    }

    private static Check check(String code, String level, List<String> pendientes) {
        return new Check(code, pendientes.isEmpty() ? OK : level, pendientes.size(),
                pendientes.stream().limit(NOMBRES).toList());
    }

    private static String motivos(List<Check> checks, String level) {
        return String.join("; ", checks.stream().filter(c -> c.level().equals(level)).map(PeriodClosingService::motivo).toList());
    }

    private static String motivo(Check c) {
        String cuales = String.join(", ", c.items()) + (c.count() > c.items().size() ? "…" : "");
        return switch (c.code()) {
            case "not_ended" -> "termina el " + cuales + ", y al cerrarlo nadie podría vender ni cobrar";
            case "previous_open" -> "antes hay que cerrar " + cuales;
            case "broken_entries" -> "hay partidas en borrador o que no cuadran (" + cuales + ")";
            case "result_account" -> "falta elegir la cuenta de capital que recibe el resultado del año";
            case "open_shifts" -> "turnos de caja abiertos (" + cuales + ")";
            case "sales_without_entry" -> "documentos de venta sin partida (" + cuales + ")";
            case "payments_without_entry" -> "cobros sin partida (" + cuales + ")";
            case "fel_pending" -> "documentos sin certificar (" + cuales + ")";
            case "bank_unreconciled" -> "cuentas bancarias sin conciliar (" + cuales + ")";
            default -> c.code();
        };
    }

    private void anotar(AccountingPeriod p, Long userId, String action, String severity, String description) {
        AuditLog log = new AuditLog();
        log.setCompanyId(p.getCompanyId());
        log.setModule("accounting");
        log.setAction(action);
        log.setSeverity(severity);
        log.setDescription(description);
        log.setEntityRef(p.getName());
        if (userId != null) users.findByIdAndCompanyId(userId, p.getCompanyId()).ifPresent(log::setUser);
        audit.save(log);
    }

    private AccountingPeriod find(Long id) {
        return periods.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Período " + id + " no encontrado"));
    }
}
