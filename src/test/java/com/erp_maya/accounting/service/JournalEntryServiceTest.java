package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.dto.AccountMonthAggregate;
import com.erp_maya.accounting.dto.JournalEntryDtos;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.costcenter.domain.CostCenter;
import com.erp_maya.costcenter.repository.CostCenterRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La partida manual: su nota, su centro de costo y cómo se deshace. */
class JournalEntryServiceTest {

    private static final long EMPRESA = 7L;
    private static final LocalDate HOY = LocalDate.now();

    private final TenantContext tenant = new TenantContext();
    private final List<Account> plan = List.of(cuenta(1L, "5", "debit"), cuenta(2L, "520101", "debit"),
            cuenta(3L, "110101", "debit"), cuenta(4L, "4", "credit"), cuenta(5L, "410101", "credit"));
    private final List<CostCenter> centros = List.of(centro(8L, true), centro(9L, false));
    private final List<JournalEntry> libro = new ArrayList<>();
    private String estadoDelMes = "open";
    private final JournalEntryService diario = diario();

    @Test
    void cadaLineaConservaSuNotaYSuCentroDeCosto() {
        JournalEntryDtos.Response r = diario.create(partida(8L));
        assertEquals("Local de la zona 10", r.lines().get(0).description());
        assertEquals(8L, r.lines().get(0).costCenterId());
        assertNull(r.lines().get(1).description());   // en blanco no se guarda
        assertNull(r.lines().get(1).costCenterId());
    }

    @Test
    void elCentroTieneQueExistirYEstarActivo() {
        assertThrows(ResourceNotFoundException.class, () -> diario.create(partida(99L)));
        assertEquals("El centro de costo C9 · Centro 9 está desactivado.", falla(() -> diario.create(partida(9L))));
        assertTrue(libro.isEmpty());
    }

    @Test
    void revertirDejaElEspejoYAnulaLaOriginal() {
        Long id = diario.create(partida(8L)).id();
        JournalEntryDtos.Response rev = diario.reverse(id, "Era de otro mes");
        assertEquals(id, rev.reversesEntryId());
        assertEquals("manual", rev.entryType());
        assertEquals(HOY, rev.entryDate());
        assertEquals("Reversión de Alquiler · Era de otro mes", rev.description());
        assertEquals(0, new BigDecimal("3500").compareTo(rev.lines().get(0).credit()));
        assertEquals("Local de la zona 10", rev.lines().get(0).description());
        assertEquals(8L, rev.lines().get(0).costCenterId());   // el gasto sale del mismo centro
        assertEquals("void", diario.get(id).status());
        assertEquals("posted", rev.status());

        assertEquals("La partida " + id + " ya fue reversada", falla(() -> diario.reverse(id, null)));
        assertTrue(falla(() -> diario.reverse(rev.id(), null)).contains("ya es la reversión del #" + id));
        assertEquals(2, libro.size());
    }

    @Test
    void laDeUnDocumentoSeDeshaceConSuDocumento() {
        Long id = diario.create(partida(null)).id();
        libro.get(0).setEntryType("auto");
        libro.get(0).setSourceType("sale");
        assertTrue(falla(() -> diario.reverse(id, null)).contains("Anula el documento que lo originó"));
        // Lo de bancos no tiene un documento que anular.
        for (var e : Map.of("bank_movement", "el movimiento contrario", "bank_transfer", "el movimiento contrario",
                "bank_opening", "una partida manual al revés").entrySet()) {
            libro.get(0).setSourceType(e.getKey());
            assertTrue(falla(() -> diario.reverse(id, null)).contains(e.getValue()), e.getKey());
        }
        assertEquals("posted", libro.get(0).getStatus());
        assertThrows(ResourceNotFoundException.class, () -> diario.reverse(99L, null));
    }

    @Test
    void enUnMesCerradoNoSeRevierte() {
        Long id = diario.create(partida(null)).id();
        estadoDelMes = "closed";
        assertTrue(falla(() -> diario.reverse(id, null)).contains("está cerrado"));
        assertEquals(1, libro.size());
        assertEquals("posted", libro.get(0).getStatus());
    }

    @Test
    void loGastadoPorCentroSonSusCostosYNoSusVentas() {
        List<AccountMonthAggregate> movidos = List.of(
                mes(2L, 8L, "posted", "3500", "0"), mes(2L, 8L, "void", "100", "0"), mes(2L, 8L, "posted", "0", "100"),
                mes(2L, 9L, "draft", "999", "0"), mes(2L, null, "posted", "50", "0"), mes(5L, 8L, "posted", "0", "9000"));
        var reportes = new AccountingReportService(falso(JournalEntryLineRepository.class, Map.of("aggregateByAccountAndMonth", a -> movidos)),
                null, falso(AccountRepository.class, Map.of("findByCompanyIdOrderByCode", a -> plan)), tenant);
        assertEquals(Map.of(8L, new BigDecimal("3500")), reportes.spendingByCostCenter(HOY, HOY));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static JournalEntryDtos.Request partida(Long centro) {
        return new JournalEntryDtos.Request(null, HOY, null, "Alquiler", null, null, List.of(
                new JournalEntryDtos.LineRequest(2L, new BigDecimal("3500"), null, " Local de la zona 10 ", centro),
                new JournalEntryDtos.LineRequest(3L, null, new BigDecimal("3500"), "  ", null)));
    }

    private static AccountMonthAggregate mes(Long cuenta, Long centro, String estado, String debe, String haber) {
        return new AccountMonthAggregate(cuenta, centro, 1, estado, new BigDecimal(debe), new BigDecimal(haber));
    }

    private static String falla(Executable e) {
        return assertThrows(IllegalStateException.class, e).getMessage();
    }

    private static Account cuenta(Long id, String codigo, String naturaleza) {
        Account a = new Account();
        a.setId(id);
        a.setCompanyId(EMPRESA);
        a.setCode(codigo);
        a.setName("Cuenta " + codigo);
        a.setNormalBalance(naturaleza);
        a.setAllowsEntries(codigo.length() == 6);
        return a;
    }

    private static CostCenter centro(Long id, boolean activo) {
        CostCenter c = new CostCenter();
        c.setId(id);
        c.setCode("C" + id);
        c.setName("Centro " + id);
        c.setActive(activo);
        return c;
    }

    private JournalEntryService diario() {
        tenant.setCompanyId(EMPRESA);
        AccountRepository cuentas = falso(AccountRepository.class, Map.of(
                "findByIdAndCompanyId", a -> plan.stream().filter(c -> c.getId().equals(a[0])).findFirst()));
        AccountingPeriod mes = new AccountingPeriod();
        mes.setId(1L);
        mes.setName("Este mes");
        mes.setStartDate(HOY.withDayOfMonth(1));
        mes.setEndDate(HOY.withDayOfMonth(1).plusMonths(1).minusDays(1));
        PeriodGuard guardia = new PeriodGuard(falso(AccountingPeriodRepository.class, Map.of(
                "findByCompanyIdOrderByStartDateDesc", a -> {
                    mes.setStatus(estadoDelMes);
                    return List.of(mes);
                },
                "lockForEntry", a -> Optional.of(estadoDelMes))));
        Function<Object[], Object> porId = a -> libro.stream().filter(e -> e.getId().equals(a[0])).findFirst();
        JournalEntryRepository partidas = falso(JournalEntryRepository.class, Map.of(
                "save", a -> {
                    JournalEntry e = (JournalEntry) a[0];
                    libro.add(e);
                    e.setId((long) libro.size());
                    return e;
                },
                "update", a -> a[0], "findById", porId, "findByIdAndCompanyId", porId, "lockFor", a -> Optional.of(a[1])));
        CostCenterRepository costos = falso(CostCenterRepository.class, Map.of(
                "findByIdAndCompanyId", a -> centros.stream().filter(c -> c.getId().equals(a[0])).findFirst()));
        return new JournalEntryService(partidas, cuentas, costos, guardia,
                new PostingService(partidas, cuentas, guardia, null, null, tenant), tenant);
    }

    private static <T> T falso(Class<T> tipo, Map<String, Function<Object[], Object>> metodos) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = metodos.get(m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + tipo.getSimpleName() + "." + m.getName());
            return f.apply(args);
        }));
    }
}
