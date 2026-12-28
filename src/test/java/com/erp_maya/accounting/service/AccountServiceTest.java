package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.dto.AccountDtos;
import com.erp_maya.accounting.dto.JournalEntryDtos;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.repository.JournalTemplateRepository;
import com.erp_maya.accounting.repository.PostingRuleRepository;
import com.erp_maya.bank.domain.BankAccount;
import com.erp_maya.bank.repository.BankAccountRepository;
import com.erp_maya.budget.repository.BudgetRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Eliminar una cuenta que nadie usa, suspender la que tiene historia, y que la suspendida no entre en partidas. */
class AccountServiceTest {

    private static final long EMPRESA = 7L;

    private final List<Account> plan = new ArrayList<>();
    private final Account efectivo = cuenta(1L, "1101", "Efectivo", null, false);
    private final Account caja = cuenta(2L, "110101", "Caja", efectivo, true);
    private final Account bancos = cuenta(3L, "110102", "Bancos", efectivo, true);

    private final Map<Long, Long> movimientos = new HashMap<>();
    private final Map<Long, List<JournalTemplate>> plantillas = new HashMap<>();
    private final Map<Long, List<BankAccount>> bancarias = new HashMap<>();
    private final Map<String, List<Integer>> presupuestos = new HashMap<>();
    private final List<CompanySetting> ajustes = new ArrayList<>();
    private final List<Object> borrados = new ArrayList<>();
    private final Map<String, Function<Object[], Object>> datos = new HashMap<>();
    private final TenantContext tenant = new TenantContext();
    private final AccountService servicio = servicio();

    // ── Eliminar ─────────────────────────────────────────────────────────

    @Test
    void seEliminaLaQueNadieUsaYSeLlevaLosAjustesQueYaNadieLee() {
        CompanySetting viejo = ajuste("posting.tax_credit", "2");
        ajuste("posting.revenue", "99");
        servicio.delete(2L);
        assertEquals(List.of(viejo, caja), borrados);
    }

    @Test
    void noSeEliminaLaQueEstaEnUsoYDiceDonde() {
        movimientos.put(2L, 4L);
        plantillas.put(2L, List.of(plantilla("Venta de contado", true), plantilla("Vieja", false)));
        bancarias.put(2L, List.of(bancaria("BI monetaria", "active")));
        presupuestos.put("110101", List.of(2026));
        ajuste("posting.bank", "2");

        var e = assertThrows(IllegalStateException.class, () -> servicio.delete(2L));
        assertEquals("La cuenta 110101 está en uso y no se puede eliminar: tiene 4 movimientos; "
                + "está en plantillas de partidas (Venta de contado, Vieja); "
                + "está asignada a cuentas bancarias (BI monetaria); "
                + "está configurada para los cobros por banco; está en presupuestos (2026).", e.getMessage());
        assertTrue(borrados.isEmpty());
    }

    @Test
    void noSeEliminaLaQueTieneSubcuentasAunqueEstenSuspendidas() {
        caja.setActive(false);
        bancos.setActive(false);
        var e = assertThrows(IllegalStateException.class, () -> servicio.delete(1L));
        assertTrue(e.getMessage().contains("tiene subcuentas (110101, 110102)"), e.getMessage());
    }

    // ── Suspender y habilitar ────────────────────────────────────────────

    @Test
    void seSuspendeUnaConMovimientosYPresupuestosYSeVuelveAHabilitar() {
        movimientos.put(2L, 1L);
        presupuestos.put("110101", List.of(2026));
        plantillas.put(2L, List.of(plantilla("Apagada", false)));
        bancarias.put(2L, List.of(bancaria("Cerrada", "inactive")));

        AccountDtos.Usage uso = servicio.usage(2L);
        assertFalse(uso.canDelete());
        assertTrue(uso.canSuspend());
        assertEquals(List.of("movements", "templates", "bank_accounts", "budgets"),
                uso.items().stream().map(AccountDtos.UsageItem::kind).toList());

        assertFalse(servicio.suspend(2L).active());
        assertTrue(servicio.enable(2L).active());
    }

    @Test
    void noSeSuspendeLaQueDetendriaUnaOperacion() {
        plantillas.put(2L, List.of(plantilla("Venta de contado", true), plantilla("Vieja", false)));
        var e = assertThrows(IllegalStateException.class, () -> servicio.suspend(2L));
        assertEquals("La cuenta 110101 no se puede suspender todavía: "
                + "está en plantillas de partidas (Venta de contado). Cámbialo primero.", e.getMessage());
        assertTrue(caja.getActive());

        ajuste("asset_disposal.loss_account", "3");
        assertThrows(IllegalStateException.class, () -> servicio.suspend(3L));
    }

    @Test
    void elGrupoSeSuspendeDespuesDeSusSubcuentasYSeHabilitaAntes() {
        var e = assertThrows(IllegalStateException.class, () -> servicio.suspend(1L));
        assertTrue(e.getMessage().contains("110101, 110102"), e.getMessage());

        servicio.suspend(2L);
        servicio.suspend(3L);
        assertFalse(servicio.suspend(1L).active());

        e = assertThrows(IllegalStateException.class, () -> servicio.enable(2L));
        assertTrue(e.getMessage().contains("La cuenta padre 1101 está suspendida"), e.getMessage());
        servicio.enable(1L);
        assertTrue(servicio.enable(2L).active());
    }

    @Test
    void deUnaSuspendidaNoCuelgaNadaNuevoPeroSusHijasSeEditan() {
        servicio.suspend(2L);
        servicio.suspend(3L);
        servicio.suspend(1L);
        var nueva = new AccountDtos.Request("110103", "Caja chica", 1L, 4, "debit", true);
        assertThrows(IllegalStateException.class, () -> servicio.create(nueva));

        var r = servicio.update(2L, new AccountDtos.Request("110101", "Caja general", 1L, 4, "debit", true));
        assertEquals("Caja general", r.name());
        assertFalse(r.active(), "editarla no la habilita");
    }

    @Test
    void laDeDetalleNoSeVuelveAgrupadoraMientrasLaUseUnaPlantillaActiva() {
        var agrupadora = new AccountDtos.Request("110101", "Caja", 1L, 4, "debit", false);
        plantillas.put(2L, List.of(plantilla("Venta de contado", true), plantilla("Vieja", false)));
        var e = assertThrows(IllegalStateException.class, () -> servicio.update(2L, agrupadora));
        assertEquals("La cuenta 110101 tiene que seguir siendo de detalle: "
                + "está en plantillas de partidas (Venta de contado). Cámbialo primero.", e.getMessage());
        assertTrue(caja.getAllowsEntries());

        // Lo demás se le puede cambiar, y con la plantilla apagada también esto.
        servicio.update(2L, new AccountDtos.Request("110101", "Caja general", 1L, 4, "debit", true));
        plantillas.put(2L, List.of(plantilla("Vieja", false)));
        movimientos.put(2L, 4L);
        cuenta(9L, "11010101", "Caja chica", caja, true);
        assertFalse(servicio.update(2L, agrupadora).allowsEntries(), "ni la historia ni las subcuentas lo impiden");
    }

    // ── Partidas ─────────────────────────────────────────────────────────

    @Test
    void laPartidaManualSoloAceptaHabilitadas() {
        var partidas = new JournalEntryService(repo(JournalEntryRepository.class), repo(AccountRepository.class), null,
                new PeriodGuard(repo(AccountingPeriodRepository.class)), null, tenant);
        var pedido = new JournalEntryDtos.Request(null, LocalDate.of(2026, 12, 1), "manual", "Depósito", null, null,
                List.of(new JournalEntryDtos.LineRequest(3L, BigDecimal.TEN, null, null, null),
                        new JournalEntryDtos.LineRequest(2L, null, BigDecimal.TEN, null, null)));
        assertDoesNotThrow(() -> partidas.create(pedido));

        servicio.suspend(3L);
        var e = assertThrows(IllegalStateException.class, () -> partidas.create(pedido));
        assertTrue(e.getMessage().startsWith("La cuenta 110102 · Bancos está suspendida"), e.getMessage());
    }

    @Test
    void laPartidaAutomaticaTampocoAceptaSuspendidas() {
        var posting = new PostingService(repo(JournalEntryRepository.class), repo(AccountRepository.class),
                new PeriodGuard(repo(AccountingPeriodRepository.class)), repo(CompanySettingRepository.class),
                repo(PostingRuleRepository.class), tenant);
        ajuste("posting.cash", "2");
        ajuste("posting.other", "3");
        var porId = List.of(PostingService.Line.debitAccount("posting.other", 3L, BigDecimal.TEN, null, null),
                PostingService.Line.credit("posting.cash", BigDecimal.TEN, null, null));
        var porClave = List.of(PostingService.Line.debit("posting.other", BigDecimal.TEN, null, null),
                PostingService.Line.credit("posting.cash", BigDecimal.TEN, null, null));
        assertDoesNotThrow(() -> posting.post("sale", 1L, LocalDate.of(2026, 12, 1), "Venta", null, porId));

        servicio.suspend(3L);
        for (var lineas : List.of(porId, porClave)) {
            var e = assertThrows(IllegalStateException.class,
                    () -> posting.post("sale", 2L, LocalDate.of(2026, 12, 1), "Venta", null, lineas));
            assertTrue(e.getMessage().contains("110102 · Bancos está suspendida"), e.getMessage());
        }
    }

    // ── Datos de prueba ──────────────────────────────────────────────────

    private Account cuenta(Long id, String codigo, String nombre, Account padre, boolean detalle) {
        Account a = new Account();
        a.setId(id);
        a.setCompanyId(EMPRESA);
        a.setCode(codigo);
        a.setName(nombre);
        a.setLevel(padre == null ? 3 : padre.getLevel() + 1);
        a.setNormalBalance("debit");
        a.setAllowsEntries(detalle);
        a.setParent(padre);
        plan.add(a);
        return a;
    }

    private static JournalTemplate plantilla(String nombre, boolean activa) {
        JournalTemplate t = new JournalTemplate();
        t.setName(nombre);
        t.setActive(activa);
        return t;
    }

    private static BankAccount bancaria(String alias, String estado) {
        BankAccount b = new BankAccount();
        b.setAlias(alias);
        b.setStatus(estado);
        return b;
    }

    private CompanySetting ajuste(String clave, String valor) {
        CompanySetting s = new CompanySetting();
        s.setCompanyId(EMPRESA);
        s.setSettingKey(clave);
        s.setSettingValue(valor);
        ajustes.add(s);
        return s;
    }

    private AccountService servicio() {
        tenant.setCompanyId(EMPRESA);
        Function<Object[], Object> porId = a -> plan.stream().filter(c -> c.getId().equals(a[0])).findFirst();
        datos.put("AccountRepository.findByIdAndCompanyId", porId);
        datos.put("AccountRepository.findById", porId);
        datos.put("AccountRepository.existsByParentId", a -> !hijas(a[0]).isEmpty());
        datos.put("AccountRepository.findByParentIdOrderByCode", a -> hijas(a[0]));
        datos.put("AccountRepository.update", a -> a[0]);
        datos.put("AccountRepository.delete", a -> borrados.add(a[0]));
        datos.put("JournalEntryLineRepository.countByAccountId", a -> movimientos.getOrDefault(a[0], 0L));
        datos.put("JournalTemplateRepository.findUsingAccount", a -> plantillas.getOrDefault(a[0], List.of()));
        datos.put("BankAccountRepository.findByGlAccountId", a -> bancarias.getOrDefault(a[0], List.of()));
        datos.put("BudgetRepository.findYearsUsingAccount", a -> presupuestos.getOrDefault(a[1], List.of()));
        datos.put("CompanySettingRepository.findByCompanyId", a -> ajustes);
        datos.put("CompanySettingRepository.findByCompanyIdAndSettingKey", a -> ajustes.stream()
                .filter(s -> s.getSettingKey().equals(a[1])).findFirst());
        datos.put("CompanySettingRepository.delete", a -> borrados.add(a[0]));
        datos.put("JournalEntryRepository.save", a -> (JournalEntry) a[0]);
        datos.put("AccountingPeriodRepository.findByCompanyIdOrderByStartDateDesc", a -> List.of());
        datos.put("AccountingPeriodRepository.save", a -> a[0]);
        var uso = new AccountUsageService(repo(AccountRepository.class), repo(JournalEntryLineRepository.class),
                repo(JournalTemplateRepository.class), repo(BankAccountRepository.class),
                repo(CompanySettingRepository.class), repo(BudgetRepository.class));
        return new AccountService(repo(AccountRepository.class), uso, repo(CompanySettingRepository.class), tenant);
    }

    private List<Account> hijas(Object padreId) {
        return plan.stream().filter(c -> c.getParent() != null && c.getParent().getId().equals(padreId)).toList();
    }

    /** Lo que no está en `datos` falla: así se nota si una operación toca algo que no debe. */
    private <T> T repo(Class<T> tipo) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = datos.get(tipo.getSimpleName() + "." + m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + tipo.getSimpleName() + "." + m.getName());
            Object r = f.apply(args);
            return m.getReturnType() == void.class ? null : r;
        }));
    }
}
