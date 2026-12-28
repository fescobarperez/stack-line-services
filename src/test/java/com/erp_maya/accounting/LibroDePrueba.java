package com.erp_maya.accounting;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.domain.JournalTemplateLine;
import com.erp_maya.accounting.domain.PostingRule;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.repository.PostingRuleRepository;
import com.erp_maya.accounting.service.DefaultPostingTemplates;
import com.erp_maya.accounting.service.PeriodGuard;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.common.TenantContext;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/** Una contabilidad en memoria con el plan y las plantillas con que nace una empresa. */
public class LibroDePrueba {

    public static final long EMPRESA = 7L;

    public final List<JournalEntry> partidas = new ArrayList<>();
    public final List<YearMonth> cerrados = new ArrayList<>();
    public final TenantContext tenant = deLaEmpresa();
    public boolean conPlantillas = true;

    private final List<Account> plan = DefaultPostingTemplates.ACCOUNTS.stream().map(d -> {
        Account a = new Account();
        a.setId(Long.valueOf(d.code()));
        a.setCompanyId(EMPRESA);
        a.setCode(d.code());
        a.setName(d.name());
        a.setAllowsEntries(true);
        return a;
    }).toList();

    public final AccountRepository cuentas = falso(AccountRepository.class, Map.of(
            "findById", a -> cuenta(a[0]), "findByIdAndCompanyId", a -> cuenta(a[0])));
    public final JournalEntryRepository libro;
    public final PostingService posting;

    public LibroDePrueba() {
        AccountingPeriodRepository meses = falso(AccountingPeriodRepository.class, Map.of(
                "findByCompanyIdOrderByStartDateDesc", a -> cerrados.stream().map(LibroDePrueba::cerrado).toList(),
                "lockForEntry", a -> Optional.of("open"),
                "save", a -> a[0]));
        libro = falso(JournalEntryRepository.class, Map.of("save", a -> {
            JournalEntry e = (JournalEntry) a[0];
            e.setId(900L + partidas.size());
            partidas.add(e);
            return e;
        }, "update", a -> a[0],
                "findById", a -> partidas.stream().filter(e -> e.getId().equals(a[0])).findFirst(),
                "findByCompanyIdAndSourceTypeAndSourceId", a -> partidas.stream()
                        .filter(e -> a[1].equals(e.getSourceType()) && a[2].equals(e.getSourceId())).toList()));
        PostingRuleRepository reglas = falso(PostingRuleRepository.class, Map.of("findByCompanyIdAndUseCase", a -> regla(a[1])));
        posting = new PostingService(libro, cuentas, new PeriodGuard(meses), null, reglas, tenant);
    }

    /** «D 520101 4500.00» por renglón. */
    public List<String> renglones(int partida) {
        return partidas.get(partida).getLines().stream().map(l -> l.getDebit().signum() != 0
                ? "D " + l.getAccount().getCode() + " " + l.getDebit() : "C " + l.getAccount().getCode() + " " + l.getCredit()).toList();
    }

    private Optional<Account> cuenta(Object id) {
        return plan.stream().filter(c -> c.getId().equals(id)).findFirst();
    }

    private Optional<PostingRule> regla(Object caso) {
        return DefaultPostingTemplates.TEMPLATES.stream().filter(t -> conPlantillas && t.useCase().code().equals(caso)).findFirst().map(d -> {
            JournalTemplate t = new JournalTemplate();
            t.setUseCase(d.useCase().code());
            t.setName(d.name());
            t.setActive(true);
            d.lines().forEach(l -> {
                JournalTemplateLine linea = new JournalTemplateLine();
                linea.setSide(l.side());
                linea.setAccount(cuenta(Long.valueOf(l.accountCode())).orElseThrow());
                linea.setUsesDocumentAccount(l.usesDocumentAccount());
                linea.setAmounts(String.join(",", l.amounts()));
                linea.setDescription(l.description());
                t.getLines().add(linea);
            });
            PostingRule r = new PostingRule();
            r.setTemplate(t);
            r.setActive(true);
            return r;
        });
    }

    private static AccountingPeriod cerrado(YearMonth mes) {
        AccountingPeriod p = new AccountingPeriod();
        p.setName(PeriodGuard.nombreDe(mes));
        p.setStartDate(mes.atDay(1));
        p.setEndDate(mes.atEndOfMonth());
        p.setStatus("closed");
        return p;
    }

    public static TenantContext deLaEmpresa() {
        TenantContext t = new TenantContext();
        t.setCompanyId(EMPRESA);
        return t;
    }

    /** Saldo de una cuenta en lo que va del libro: lo cargado menos lo abonado. */
    public java.math.BigDecimal saldo(String codigo) {
        return partidas.stream().flatMap(e -> e.getLines().stream()).filter(l -> codigo.equals(l.getAccount().getCode()))
                .map(l -> l.getDebit().subtract(l.getCredit())).reduce(java.math.BigDecimal.ZERO, java.math.BigDecimal::add);
    }

    public static LocalDate hoy() { return LocalDate.now(PeriodGuard.GUATEMALA); }

    /** Un repositorio que solo contesta lo que se le enseña. */
    public static <T> T falso(Class<T> tipo, Map<String, Function<Object[], Object>> metodos) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = metodos.get(m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + tipo.getSimpleName() + "." + m.getName());
            return f.apply(args);
        }));
    }
}
