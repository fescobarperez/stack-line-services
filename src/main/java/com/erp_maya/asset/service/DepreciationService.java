package com.erp_maya.asset.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.service.PeriodGuard;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.asset.domain.AssetDepreciation;
import com.erp_maya.asset.domain.FixedAsset;
import com.erp_maya.asset.dto.AssetDtos;
import com.erp_maya.asset.repository.AssetDepreciationRepository;
import com.erp_maya.asset.repository.FixedAssetRepository;
import com.erp_maya.common.TenantContext;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * La depreciación de cada mes (línea recta: costo × tasa anual / 12), con una
 * sola partida para todos los activos.
 *
 * Un activo se deprecia desde el mes en que se compró hasta quedar en cero, y
 * una sola vez por mes. Si después de registrar el mes se agrega otro activo, se
 * puede volver a registrar: entra solo el que faltaba.
 */
@Singleton
public class DepreciationService {

    static final String SOURCE = "asset_depreciation";
    private static final BigDecimal DOCE = new BigDecimal("12");
    /** Cuántos meses hacia atrás se revisa si quedó algo sin registrar. */
    private static final int MESES_ATRAS = 12;

    private final FixedAssetRepository assets;
    private final AssetDepreciationRepository depreciations;
    private final AccountRepository accounts;
    private final PostingService posting;
    private final TenantContext tenant;

    public DepreciationService(FixedAssetRepository assets, AssetDepreciationRepository depreciations,
                               AccountRepository accounts, PostingService posting, TenantContext tenant) {
        this.assets = assets;
        this.depreciations = depreciations;
        this.accounts = accounts;
        this.posting = posting;
        this.tenant = tenant;
    }

    @Transactional
    public AssetDtos.Month month(String period) {
        YearMonth mes = mes(period);
        List<FixedAsset> todos = assets.findByCompanyId(tenant.getCompanyId());
        Map<YearMonth, Map<Long, BigDecimal>> registradas = registradas(mes);
        Map<Long, BigDecimal> delMes = registradas.getOrDefault(mes, Map.of());

        List<AssetDtos.MonthLine> lineas = new ArrayList<>();
        BigDecimal registrado = BigDecimal.ZERO;
        for (FixedAsset a : todos) {
            BigDecimal ya = delMes.get(a.getId());
            BigDecimal monto = ya != null ? ya : cuota(a, mes);
            if (ya == null && monto.signum() == 0) continue;
            if (ya != null) registrado = registrado.add(ya);
            lineas.add(new AssetDtos.MonthLine(a.getId(), a.getAssetCode(), a.getName(), a.getCategory(), monto, ya != null));
        }
        Map<String, BigDecimal> montos = montos(todos, delMes, mes);
        BigDecimal pendiente = montos.get("depreciacion");

        List<AssetDtos.EntryLine> partida = List.of();
        String problema = null;
        if (mes.isAfter(YearMonth.now(PeriodGuard.GUATEMALA))) {
            problema = FUTURO;
        } else if (pendiente.signum() > 0) {
            try {
                partida = posting.previewCase(PostingCase.ACTIVOS_DEPRECIACION, descripcion(mes), referencia(mes), montos)
                        .stream().map(this::linea).toList();
            } catch (IllegalStateException e) {
                problema = e.getMessage();   // sin plantilla, o una que no cuadra
            }
        }

        List<String> anteriores = new ArrayList<>();
        for (YearMonth m = mes.minusMonths(MESES_ATRAS); m.isBefore(mes); m = m.plusMonths(1)) {
            if (montos(todos, registradas.getOrDefault(m, Map.of()), m).get("depreciacion").signum() > 0) anteriores.add(m.toString());
        }
        return new AssetDtos.Month(mes.toString(), lineas, pendiente, registrado, partida, problema, anteriores);
    }

    @Transactional
    public AssetDtos.Month register(String period) {
        Long companyId = tenant.getCompanyId();
        YearMonth mes = mes(period);
        if (mes.isAfter(YearMonth.now(PeriodGuard.GUATEMALA))) throw new IllegalStateException(FUTURO);

        Map<Long, BigDecimal> delMes = registradas(mes).getOrDefault(mes, Map.of());
        List<FixedAsset> faltan = assets.findByCompanyId(companyId).stream()
                .filter(a -> !delMes.containsKey(a.getId()) && cuota(a, mes).signum() > 0).toList();
        if (faltan.isEmpty()) {
            throw new IllegalStateException("No hay depreciación por registrar en " + PeriodGuard.nombreDe(mes) + ".");
        }

        LocalDate fin = mes.atEndOfMonth();
        JournalEntry partida = posting.postCase(PostingCase.ACTIVOS_DEPRECIACION, SOURCE, null, posting.dateFor(fin),
                descripcion(mes), referencia(mes), null, montos(faltan, Map.of(), mes), null, null);
        for (FixedAsset a : faltan) {
            BigDecimal cuota = cuota(a, mes);
            BigDecimal acumulada = a.getAccumulatedDepreciation().add(cuota);
            a.setAccumulatedDepreciation(acumulada);
            a.setBookValue(a.getPurchaseCost().subtract(acumulada));
            assets.update(a);

            AssetDepreciation d = new AssetDepreciation();
            d.setCompanyId(companyId);
            d.setFixedAsset(a);
            d.setPeriodDate(fin);
            d.setDepreciationAmount(cuota);
            d.setAccumulatedAmount(acumulada);
            d.setBookValue(a.getBookValue());
            d.setJournalEntryId(partida.getId());
            depreciations.save(d);
        }
        return month(period);
    }

    private static final String FUTURO = "Ese mes todavía no llega: su depreciación se registra cuando empiece.";

    /** Lo que pierde de valor en ese mes; cero si no le toca. */
    private static BigDecimal cuota(FixedAsset a, YearMonth mes) {
        BigDecimal tasa = a.getDepreciationRate();
        if (AssetService.BAJA.equals(a.getStatus()) || tasa == null || a.getPurchaseCost() == null) return BigDecimal.ZERO;
        if (a.getAcquiredDate() != null && YearMonth.from(a.getAcquiredDate()).isAfter(mes)) return BigDecimal.ZERO;
        BigDecimal mensual = a.getPurchaseCost().multiply(tasa).divide(DOCE, 2, RoundingMode.HALF_UP);
        // La última cuota es lo que falte: nunca se deprecia más de lo que costó.
        return mensual.min(a.getPurchaseCost().subtract(a.getAccumulatedDepreciation())).max(BigDecimal.ZERO);
    }

    /** El total y lo de cada categoría, de los activos que no están en `ya`. */
    private static Map<String, BigDecimal> montos(List<FixedAsset> activos, Map<Long, BigDecimal> ya, YearMonth mes) {
        Map<String, BigDecimal> m = new HashMap<>();
        m.put("depreciacion", BigDecimal.ZERO);
        for (FixedAsset a : activos) {
            if (ya.containsKey(a.getId())) continue;
            BigDecimal cuota = cuota(a, mes);
            if (cuota.signum() == 0) continue;
            m.merge("depreciacion", cuota, BigDecimal::add);
            boolean conocida = a.getCategory() != null && PostingCase.ACTIVOS_DEPRECIACION.hasAmount(a.getCategory());
            m.merge(conocida ? a.getCategory() : "otros", cuota, BigDecimal::add);
        }
        return m;
    }

    /** Lo ya registrado por mes y activo, en el mes pedido y los anteriores que se revisan. */
    private Map<YearMonth, Map<Long, BigDecimal>> registradas(YearMonth mes) {
        Map<YearMonth, Map<Long, BigDecimal>> m = new HashMap<>();
        for (AssetDepreciation d : depreciations.findByCompanyIdAndPeriodDateBetween(tenant.getCompanyId(),
                mes.minusMonths(MESES_ATRAS).atDay(1), mes.atEndOfMonth())) {
            m.computeIfAbsent(YearMonth.from(d.getPeriodDate()), k -> new HashMap<>())
                    .merge(d.getFixedAsset().getId(), d.getDepreciationAmount(), BigDecimal::add);
        }
        return m;
    }

    private AssetDtos.EntryLine linea(PostingService.Line l) {
        Account cuenta = accounts.findByIdAndCompanyId(l.accountId(), tenant.getCompanyId()).orElse(null);
        return new AssetDtos.EntryLine(cuenta != null ? cuenta.getCode() : "", cuenta != null ? cuenta.getName() : "",
                l.description(), l.debit(), l.credit());
    }

    private static String descripcion(YearMonth mes) { return "Depreciación de " + PeriodGuard.nombreDe(mes); }

    private static String referencia(YearMonth mes) { return "DEP-" + mes; }

    private static YearMonth mes(String period) {
        try {
            return YearMonth.parse(period.trim());
        } catch (DateTimeException e) {
            throw new IllegalStateException("El mes va como 2026-12.");
        }
    }
}
