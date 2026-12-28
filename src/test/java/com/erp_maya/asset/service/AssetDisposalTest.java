package com.erp_maya.asset.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.service.PeriodGuard;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.asset.domain.FixedAsset;
import com.erp_maya.asset.dto.AssetDtos;
import com.erp_maya.asset.repository.FixedAssetRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Que la baja de un activo entre al libro por la misma puerta que lo demás. */
class AssetDisposalTest {

    private static final long EMPRESA = 7L;
    private final FixedAsset activo = activo();
    private final List<JournalEntry> libro = new ArrayList<>();
    private final Map<String, String> cuentas = Map.of(AssetService.KEY_ASSET_ACCOUNT, "1",
            AssetService.KEY_DEPR_ACCOUNT, "2", AssetService.KEY_LOSS_ACCOUNT, "3");

    @Test
    void noSeDaDeBajaEnUnMesCerradoYSuPartidaLlevaElPeriodoDeSuFecha() {
        String e = assertThrows(IllegalStateException.class, () -> baja("2025-11-29")).getMessage();
        assertTrue(e.contains("Noviembre 2025 está cerrado"), e);
        assertEquals("active", activo.getStatus());
        assertTrue(libro.isEmpty());

        baja("2025-12-05");
        assertEquals("baja", activo.getStatus());
        JournalEntry p = libro.get(0);
        assertEquals("Diciembre 2025", p.getPeriod().getName());
        assertEquals("asset_disposal", p.getSourceType());
        assertEquals("AF-1", p.getReference());
        assertEquals(p.getId(), activo.getDisposalJournalEntryId());
        assertEquals(List.of("2 400.00/0.00", "3 200.00/0.00", "1 0.00/600.00"), p.getLines().stream()
                .map(l -> l.getAccount().getId() + " " + l.getDebit() + "/" + l.getCredit()).toList());
    }

    private void baja(String fecha) {
        servicio().dispose(5L, new AssetDtos.DisposeRequest(LocalDate.parse(fecha), null));
    }

    private AssetService servicio() {
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(EMPRESA);
        AccountRepository plan = falso(AccountRepository.class, Map.of(
                "findById", a -> Optional.of(cuenta((Long) a[0])),
                "findByIdAndCompanyId", a -> Optional.of(cuenta((Long) a[0]))));
        CompanySettingRepository ajustes = falso(CompanySettingRepository.class, Map.of(
                "findByCompanyIdAndSettingKey", a -> Optional.ofNullable(cuentas.get(a[1])).map(v -> {
                    CompanySetting s = new CompanySetting();
                    s.setSettingValue(v);
                    return s;
                })));
        PeriodGuard periodos = new PeriodGuard(falso(AccountingPeriodRepository.class, Map.of(
                "findByCompanyIdOrderByStartDateDesc", a -> List.of(
                        periodo("Diciembre 2025", "2025-12-01", "2025-12-31", "open"),
                        periodo("Noviembre 2025", "2025-11-01", "2025-11-30", "closed")),
                "lockForEntry", a -> Optional.of("open"))));
        JournalEntryRepository entradas = falso(JournalEntryRepository.class, Map.of("save", a -> {
            JournalEntry e = (JournalEntry) a[0];
            e.setId(900L);
            libro.add(e);
            return e;
        }));
        return new AssetService(falso(FixedAssetRepository.class, Map.of(
                "findByIdAndCompanyId", a -> Optional.of(activo), "update", a -> a[0])),
                null, null, plan, new PostingService(entradas, plan, periodos, ajustes, null, tenant), ajustes, null, tenant);
    }

    private static FixedAsset activo() {
        FixedAsset a = new FixedAsset();
        a.setCompanyId(EMPRESA);
        a.setAssetCode("AF-1");
        a.setName("Silla");
        a.setPurchaseCost(new BigDecimal("600"));
        a.setAccumulatedDepreciation(new BigDecimal("400"));
        a.setStatus("active");
        return a;
    }

    private static Account cuenta(Long id) {
        Account a = new Account();
        a.setId(id);
        a.setCompanyId(EMPRESA);
        a.setCode("C" + id);
        return a;
    }

    private static AccountingPeriod periodo(String nombre, String desde, String hasta, String estado) {
        AccountingPeriod p = new AccountingPeriod();
        p.setId((long) nombre.hashCode());
        p.setName(nombre);
        p.setStartDate(LocalDate.parse(desde));
        p.setEndDate(LocalDate.parse(hasta));
        p.setStatus(estado);
        return p;
    }

    private static <T> T falso(Class<T> tipo, Map<String, Function<Object[], Object>> respuestas) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = respuestas.get(m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + tipo.getSimpleName() + "." + m.getName());
            return f.apply(args);
        }));
    }
}
