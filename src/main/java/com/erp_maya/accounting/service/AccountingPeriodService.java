package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.dto.AccountingPeriodDtos;
import com.erp_maya.accounting.dto.PeriodEntryCount;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** Los períodos contables: verlos y abrir nuevos. Cerrar y reabrir va en {@link PeriodClosingService}. */
@Singleton
public class AccountingPeriodService {

    private final AccountingPeriodRepository repository;
    private final JournalEntryRepository entries;
    private final UserRepository users;
    private final TenantContext tenant;

    public AccountingPeriodService(AccountingPeriodRepository repository, JournalEntryRepository entries,
                                   UserRepository users, TenantContext tenant) {
        this.repository = repository;
        this.entries = entries;
        this.users = users;
        this.tenant = tenant;
    }

    @Transactional
    public List<AccountingPeriodDtos.Response> list() {
        Long companyId = tenant.getCompanyId();
        List<AccountingPeriod> todos = repository.findByCompanyIdOrderByStartDateDesc(companyId);
        Map<Long, Long> partidas = entries.countByPeriod(companyId).stream()
                .collect(Collectors.toMap(PeriodEntryCount::periodId, PeriodEntryCount::entries));
        return todos.stream().map(p -> toResponse(p, todos, partidas.getOrDefault(p.getId(), 0L))).toList();
    }

    @Transactional
    public AccountingPeriodDtos.Response get(Long id) {
        return list().stream().filter(p -> p.id().equals(id)).findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("Período " + id + " no encontrado"));
    }

    /**
     * Abre un período. No puede encimarse con otro (una fecha tendría dos), ni
     * quedar antes de lo ya cerrado, ni cruzar el año: el cierre del ejercicio
     * corta el 31 de diciembre.
     */
    @Transactional
    public AccountingPeriodDtos.Response create(AccountingPeriodDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        String name = req.name().trim();
        LocalDate desde = req.startDate();
        LocalDate hasta = req.endDate();
        List<AccountingPeriod> todos = repository.findByCompanyIdOrderByStartDateDesc(companyId);

        if (hasta.isBefore(desde)) {
            throw new IllegalStateException("El período termina antes de empezar: revisa las fechas.");
        }
        if (desde.getYear() != hasta.getYear()) {
            throw new IllegalStateException("Un período no puede cruzar el 31 de diciembre: ahí cierra el ejercicio.");
        }
        for (AccountingPeriod p : todos) {
            if (p.getName().equalsIgnoreCase(name)) {
                throw new IllegalStateException("Ya existe un período con el nombre " + p.getName() + ".");
            }
            if (!desde.isAfter(p.getEndDate()) && !hasta.isBefore(p.getStartDate())) {
                throw new IllegalStateException("Esas fechas se enciman con " + p.getName() + " ("
                        + PeriodGuard.DIA.format(p.getStartDate()) + " al " + PeriodGuard.DIA.format(p.getEndDate()) + ").");
            }
        }
        LocalDate cierre = PeriodGuard.lastClosed(todos);
        if (cierre != null && !desde.isAfter(cierre)) {
            throw new IllegalStateException("La contabilidad está cerrada hasta el " + PeriodGuard.DIA.format(cierre)
                    + "; un período anterior no admitiría movimientos.");
        }

        AccountingPeriod p = new AccountingPeriod();
        p.setCompanyId(companyId);
        p.setName(name);
        p.setStartDate(desde);
        p.setEndDate(hasta);
        return get(repository.save(p).getId());
    }

    private AccountingPeriodDtos.Response toResponse(AccountingPeriod p, List<AccountingPeriod> todos, long partidas) {
        return new AccountingPeriodDtos.Response(p.getId(), p.getName(), p.getStartDate(), p.getEndDate(), p.getStatus(),
                partidas, p.closesYear(), p.equals(primeroAbierto(todos)), p.equals(ultimoCerrado(todos)),
                p.getClosedAt(), nombre(p.getClosedBy(), p.getCompanyId()),
                p.getReopenedAt(), nombre(p.getReopenedBy(), p.getCompanyId()), p.getReopenReason());
    }

    private String nombre(Long userId, Long companyId) {
        return userId == null ? null : users.findByIdAndCompanyId(userId, companyId).map(User::getName).orElse(null);
    }

    /** El que toca cerrar. Los períodos vienen del más nuevo al más antiguo. */
    static AccountingPeriod primeroAbierto(List<AccountingPeriod> todos) {
        return todos.stream().filter(AccountingPeriod::open).reduce((a, b) -> b).orElse(null);
    }

    /** El único que se puede reabrir: abrir uno anterior cambiaría los que le siguen. */
    static AccountingPeriod ultimoCerrado(List<AccountingPeriod> todos) {
        return todos.stream().filter(p -> !p.open()).findFirst().orElse(null);
    }
}
