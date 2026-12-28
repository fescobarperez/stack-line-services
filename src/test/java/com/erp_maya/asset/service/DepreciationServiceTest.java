package com.erp_maya.asset.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.accounting.service.PeriodGuard;
import com.erp_maya.asset.domain.AssetDepreciation;
import com.erp_maya.asset.domain.FixedAsset;
import com.erp_maya.asset.dto.AssetDtos;
import com.erp_maya.asset.repository.AssetDepreciationRepository;
import com.erp_maya.asset.repository.FixedAssetRepository;
import com.erp_maya.sequence.service.DocumentSequenceService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

import static com.erp_maya.accounting.LibroDePrueba.falso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La depreciación de cada mes y los cambios a un activo. */
class DepreciationServiceTest {

    private static final YearMonth ESTE = YearMonth.now(PeriodGuard.GUATEMALA);
    private static final YearMonth ANTES = ESTE.minusMonths(1);

    private final LibroDePrueba libro = new LibroDePrueba();
    private final List<FixedAsset> activos = new ArrayList<>();
    private final List<AssetDepreciation> cuotas = new ArrayList<>();
    private final FixedAssetRepository repo = falso(FixedAssetRepository.class, Map.of(
            "findByCompanyId", a -> activos,
            "findByIdAndCompanyId", a -> activos.stream().filter(x -> x.getId().equals(a[0])).findFirst(),
            "existsByCompanyIdAndAssetCode", a -> activos.stream().anyMatch(x -> a[1].equals(x.getAssetCode())),
            "save", a -> { FixedAsset x = (FixedAsset) a[0]; x.setId(activos.size() + 1L); activos.add(x); return x; },
            "update", a -> a[0]));
    private final DepreciationService servicio = new DepreciationService(repo, falso(AssetDepreciationRepository.class, Map.of(
            "findByCompanyIdAndPeriodDateBetween", a -> cuotas.stream()
                    .filter(c -> !c.getPeriodDate().isBefore((LocalDate) a[1]) && !c.getPeriodDate().isAfter((LocalDate) a[2])).toList(),
            "save", a -> { cuotas.add((AssetDepreciation) a[0]); return a[0]; })), libro.cuentas, libro.posting, libro.tenant);
    private final AssetService fichas = new AssetService(repo, null, null, null, libro.posting, null,
            new DocumentSequenceService(null, null, null) {
                private int n;
                @Override public String next(Numbered doc, Predicate<String> usado) {
                    String codigo;
                    do codigo = "AF-" + String.format("%06d", ++n); while (usado.test(codigo));
                    return codigo;
                }
            }, libro.tenant);

    @Test
    void unaPartidaPorTodosYCadaActivoBajaLoSuyo() {
        activo("Camión", "vehiculos", "120000", "0.20", ESTE.minusMonths(5));
        activo("Compu", "computo", "9000", "0.3333", ESTE.minusMonths(1));
        activo("Recién comprado", "computo", "9000", "0.3333", ESTE);
        activo("Vendido", "computo", "9000", "0.3333", ESTE.minusMonths(5)).setStatus("baja");

        var mes = servicio.month(ANTES.toString());
        assertEquals(List.of("Camión 2000.00 false", "Compu 249.98 false"), lineas(mes));
        assertEquals(List.of("520104 Depreciaciones 2249.98 0", "120201 Depreciación acumulada de activos 0 2249.98"),
                mes.entry().stream().map(l -> l.accountCode() + " " + l.accountName() + " " + l.debit().stripTrailingZeros().toPlainString() + " " + l.credit().stripTrailingZeros().toPlainString()).toList());
        assertNull(mes.problem());
        assertTrue(libro.partidas.isEmpty());   // mirar no registra

        var hecho = servicio.register(ANTES.toString());
        assertEquals(List.of("Camión 2000.00 true", "Compu 249.98 true"), lineas(hecho));
        assertEquals(List.of("0", "2249.98", "0"), List.of(hecho.pending().toPlainString(), hecho.registered().toPlainString(), String.valueOf(hecho.entry().size())));
        assertEquals(List.of("D 520104 2249.98", "C 120201 2249.98"), libro.renglones(0));
        var p = libro.partidas.get(0);
        assertEquals(List.of("DEP-" + ANTES, "asset_depreciation", ANTES.atEndOfMonth()), List.of(p.getReference(), p.getSourceType(), p.getEntryDate()));
        assertEquals("118000.00 / 8750.02", activos.get(0).getBookValue() + " / " + activos.get(1).getBookValue());
        assertTrue(cuotas.stream().allMatch(c -> p.getId().equals(c.getJournalEntryId())));
    }

    @Test
    void unMesNoSeRegistraDosVecesPeroSiLoQueFaltaba() {
        activo("Camión", "vehiculos", "120000", "0.20", ANTES);
        servicio.register(ANTES.toString());
        assertTrue(falla(() -> servicio.register(ANTES.toString())).contains("No hay depreciación por registrar en " + PeriodGuard.nombreDe(ANTES)));

        activo("Estante", "raro", "1200", "0.10", ANTES);
        var mes = servicio.month(ANTES.toString());
        assertEquals("10.00 pendiente, 2000.00 hecho", mes.pending() + " pendiente, " + mes.registered() + " hecho");
        servicio.register(ANTES.toString());
        assertEquals(List.of("D 520104 10.00", "C 120201 10.00"), libro.renglones(1));
        assertEquals("118000.00", activos.get(0).getBookValue().toPlainString());
    }

    @Test
    void laUltimaCuotaEsLoQueFaltaYDespuesNada() {
        activo("Silla", "mobiliario", "600", "0.20", ESTE.minusMonths(60)).setAccumulatedDepreciation(new BigDecimal("595.50"));
        servicio.register(ANTES.toString());
        assertEquals("4.50", cuotas.get(0).getDepreciationAmount().toPlainString());
        assertEquals(0, activos.get(0).getBookValue().signum());
        assertEquals(List.of(), servicio.month(ESTE.toString()).assets());
    }

    @Test
    void avisaDeLosMesesAnterioresYNoDejaAdelantarse() {
        activo("Camión", "vehiculos", "120000", "0.20", ESTE.minusMonths(3));
        servicio.register(ESTE.minusMonths(2).toString());
        assertEquals(List.of(ESTE.minusMonths(3).toString(), ANTES.toString()), servicio.month(ESTE.toString()).earlierPending());

        String luego = ESTE.plusMonths(1).toString();
        assertTrue(servicio.month(luego).problem().contains("todavía no llega"));
        assertTrue(falla(() -> servicio.register(luego)).contains("todavía no llega"));
        assertTrue(falla(() -> servicio.month("diciembre")).contains("2026-12"));
    }

    @Test
    void sinPlantillaLoDiceYConElMesCerradoVaConFechaDeHoy() {
        activo("Camión", "vehiculos", "120000", "0.20", ANTES);
        libro.conPlantillas = false;
        assertTrue(servicio.month(ANTES.toString()).problem().contains("«Depreciación del mes»"));
        falla(() -> servicio.register(ANTES.toString()));
        assertEquals("0", activos.get(0).getAccumulatedDepreciation().toPlainString());

        libro.conPlantillas = true;
        libro.cerrados.add(ANTES);
        servicio.register(ANTES.toString());
        assertEquals(LibroDePrueba.hoy(), libro.partidas.get(0).getEntryDate());
        assertEquals(ANTES.atEndOfMonth(), cuotas.get(0).getPeriodDate());   // el mes que se depreció no cambia
    }

    // ── La ficha ─────────────────────────────────────────────────────────

    @Test
    void sinCodigoTomaElSiguienteYNoSeRepite() {
        activo("Viejo", "computo", "1", "0.3333", ESTE).setAssetCode("AF-000001");
        assertEquals("AF-000002", fichas.create(ficha(null, "Nuevo", "500", "active")).assetCode());
        assertEquals("MIO-1", fichas.create(ficha("MIO-1", "Con código", "500", "active")).assetCode());
        assertTrue(falla(() -> fichas.create(ficha("MIO-1", "Otro", "500", "active"))).contains("Ya hay un activo con el código MIO-1"));
    }

    @Test
    void alCambiarloConservaLoSuyoYRecalculaSuValor() {
        FixedAsset a = activo("Camión", "vehiculos", "120000", "0.20", ANTES);
        a.setAssetCode("AF-9");
        a.setStatus("mantenimiento");
        a.setAccumulatedDepreciation(new BigDecimal("2000"));

        var r = fichas.update(a.getId(), ficha(null, "Camión blanco", "110000", null));
        assertEquals(List.of("AF-9", "Camión blanco", "mantenimiento", "108000"), List.of(r.assetCode(), r.name(), r.status(), r.bookValue().toPlainString()));

        assertTrue(falla(() -> fichas.update(a.getId(), ficha(null, "Camión", "1999", null))).contains("lo que ya se depreció (2000)"));
        assertTrue(falla(() -> fichas.update(a.getId(), ficha(null, "Camión", "110000", "baja"))).contains("«Dar de baja»"));
        assertTrue(falla(() -> fichas.delete(a.getId())).contains("dale de baja"));
        a.setStatus("baja");
        assertTrue(falla(() -> fichas.update(a.getId(), ficha(null, "Camión", "110000", null))).contains("ya está dado de baja"));
    }

    private static AssetDtos.Request ficha(String codigo, String nombre, String costo, String estado) {
        return new AssetDtos.Request(codigo, nombre, "computo", new BigDecimal(costo), ANTES.atDay(1), null, null, estado,
                new BigDecimal("0.3333"), 3, null);
    }

    private static List<String> lineas(AssetDtos.Month m) {
        return m.assets().stream().map(l -> l.name() + " " + l.amount() + " " + l.registered()).toList();
    }

    private static String falla(Executable e) { return assertThrows(IllegalStateException.class, e).getMessage(); }

    private FixedAsset activo(String nombre, String categoria, String costo, String tasa, YearMonth comprado) {
        FixedAsset a = new FixedAsset();
        a.setId(activos.size() + 1L);
        a.setCompanyId(LibroDePrueba.EMPRESA);
        a.setAssetCode("A" + a.getId());
        a.setName(nombre);
        a.setCategory(categoria);
        a.setPurchaseCost(new BigDecimal(costo));
        a.setDepreciationRate(new BigDecimal(tasa));
        a.setAcquiredDate(comprado.atDay(1));
        activos.add(a);
        return a;
    }
}
