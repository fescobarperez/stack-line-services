package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import jakarta.inject.Singleton;

import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * Decide en qué período cae una partida y si todavía se puede asentar.
 *
 * El período sale siempre de la fecha: es por fecha que suman los reportes, así
 * que una partida con otro período, o sin ninguno, cambiaba un mes cerrado sin
 * que nada lo impidiera. Todo lo que escribe en el libro pasa por aquí.
 */
@Singleton
public class PeriodGuard {

    public static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");
    static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final String[] MESES = {"Enero", "Febrero", "Marzo", "Abril", "Mayo", "Junio",
            "Julio", "Agosto", "Septiembre", "Octubre", "Noviembre", "Diciembre"};

    private final AccountingPeriodRepository periods;

    /** «Diciembre 2026». */
    public static String nombreDe(YearMonth mes) {
        return MESES[mes.getMonthValue() - 1] + " " + mes.getYear();
    }

    public PeriodGuard(AccountingPeriodRepository periods) {
        this.periods = periods;
    }

    /**
     * El período abierto de una partida automática. Si el mes no existe, se crea.
     *
     * Crear en vez de fallar es deliberado: bloquear una venta porque nadie
     * abrió el mes en Contabilidad convierte una tarea administrativa en una
     * caja registradora detenida. Un período cerrado sí bloquea — eso es una
     * decisión explícita de alguien.
     */
    public AccountingPeriod openFor(LocalDate date, Long companyId) {
        return abierto(date, companyId, null);
    }

    /**
     * El de una partida manual. Un mes futuro no se crea solo: una fecha así casi
     * siempre es un año mal escrito, y quien de verdad lo necesite lo abre antes.
     */
    public AccountingPeriod openForManual(LocalDate date, Long companyId) {
        return abierto(date, companyId, YearMonth.now(GUATEMALA).atEndOfMonth());
    }

    /** ¿Se puede asentar con esa fecha? No crea nada ni bloquea el período. */
    public boolean admits(LocalDate date, Long companyId) {
        List<AccountingPeriod> todos = periods.findByCompanyIdOrderByStartDateDesc(companyId);
        LocalDate cierre = lastClosed(todos);
        return (cierre == null || date.isAfter(cierre))
                && todos.stream().filter(p -> p.contains(date)).allMatch(AccountingPeriod::open);
    }

    private AccountingPeriod abierto(LocalDate date, Long companyId, LocalDate ultimoDiaPorCrear) {
        List<AccountingPeriod> todos = periods.findByCompanyIdOrderByStartDateDesc(companyId);
        AccountingPeriod p = todos.stream().filter(x -> x.contains(date)).findFirst().orElse(null);
        if (p != null && (!p.open() || !sigueAbierto(p))) {
            throw new IllegalStateException("El período " + p.getName()
                    + " está cerrado; no admite movimientos del " + DIA.format(date) + ".");
        }

        // Lo anterior a un período cerrado también está cerrado: entraría en su
        // saldo inicial y lo cambiaría igual.
        LocalDate cierre = lastClosed(todos);
        if (cierre != null && !date.isAfter(cierre)) {
            throw new IllegalStateException("La contabilidad está cerrada hasta el " + DIA.format(cierre)
                    + "; no admite movimientos del " + DIA.format(date) + ".");
        }
        if (p != null) return p;

        if (ultimoDiaPorCrear != null && date.isAfter(ultimoDiaPorCrear)) {
            throw new IllegalStateException("No hay período contable para el " + DIA.format(date)
                    + ". Revisa la fecha o créalo en Contabilidad → Períodos contables.");
        }
        return periods.save(mesDe(date, companyId, todos));
    }

    /** Lo relee con candado: alguien pudo cerrarlo mientras se armaba la partida. */
    private boolean sigueAbierto(AccountingPeriod p) {
        return periods.lockForEntry(p.getId()).map(AccountingPeriod.OPEN::equalsIgnoreCase).orElse(true);
    }

    /** El último día cerrado, o null si nunca se ha cerrado nada. */
    static LocalDate lastClosed(List<AccountingPeriod> todos) {
        return todos.stream().filter(p -> !p.open()).map(AccountingPeriod::getEndDate)
                .max(LocalDate::compareTo).orElse(null);
    }

    /** El mes de la fecha, recortado para no encimarse con períodos que no sean meses completos. */
    private static AccountingPeriod mesDe(LocalDate date, Long companyId, List<AccountingPeriod> todos) {
        YearMonth ym = YearMonth.from(date);
        LocalDate desde = ym.atDay(1);
        LocalDate hasta = ym.atEndOfMonth();
        for (AccountingPeriod x : todos) {
            if (x.getEndDate().isBefore(date) && !x.getEndDate().isBefore(desde)) desde = x.getEndDate().plusDays(1);
            if (x.getStartDate().isAfter(date) && !x.getStartDate().isAfter(hasta)) hasta = x.getStartDate().minusDays(1);
        }
        AccountingPeriod p = new AccountingPeriod();
        p.setCompanyId(companyId);
        p.setName(MESES[ym.getMonthValue() - 1] + " " + ym.getYear());
        p.setStartDate(desde);
        p.setEndDate(hasta);
        return p;
    }
}
