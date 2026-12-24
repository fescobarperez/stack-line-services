package com.erp_maya.quote.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.project.repository.ProjectMaterialRepositories.Materials;
import com.erp_maya.quote.domain.ChargeCategory;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.quote.domain.QuoteCharge;
import com.erp_maya.quote.domain.QuoteItem;
import com.erp_maya.quote.dto.QuoteChargeDtos;
import com.erp_maya.quote.repository.ChargeCategoryRepository;
import com.erp_maya.quote.repository.QuoteChargeRepository;
import com.erp_maya.quote.repository.QuoteRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import com.erp_maya.settings.service.TaxService;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * El total de una cotización que ya salió al cliente no cambia al cambiar la
 * configuración de la empresa; el de una que todavía se arma, sí.
 */
class QuoteFrozenTotalTest {

    private final Map<String, String> ajustes = new HashMap<>();
    private final ChargeCategory flete = concepto(1L, false);
    private final Quote cotizacion = cotizacion();
    private final QuoteChargeService servicio = servicio();

    // Líneas 1,003.33 + flete 100.00; ganancia 30 %; IVA 12 %.

    @Test
    void cambiarLosAjustesNoMueveLoQueYaSalio() {
        for (String estado : List.of("enviada", "aprobada", "convertida", "rechazada", "vencida")) {
            cotizacion.setStatus("borrador");
            ajustar("5", "down", "total_cost");
            QuoteChargeDtos.Summary alEnviar = servicio.getSummary(1L);
            assertEquals(new BigDecimal("1605.00"), alEnviar.total());

            cotizacion.setStatus(estado);
            for (List<String> cambio : List.of(List.of("0", "down", "total_cost"), List.of("100", "down", "total_cost"),
                    List.of("5", "up", "total_cost"), List.of("5", "down", "direct_cost"))) {
                ajustar(cambio.get(0), cambio.get(1), cambio.get(2));
                assertEquals(alEnviar, servicio.getSummary(1L), estado + " con " + cambio);
                assertEquals(alEnviar.total(), cotizacion.getTotal());
            }
        }
    }

    @Test
    void loQueSeEstaArmandoSigueLaConfiguracion() {
        for (String estado : List.of("borrador", "prospecto", "abierta")) {
            cotizacion.setStatus(estado);
            ajustar("0", "down", "total_cost");
            assertEquals(new BigDecimal("1606.45"), servicio.getSummary(1L).total(), estado);
            ajustar("5", "down", "total_cost");
            assertEquals(new BigDecimal("1605.00"), servicio.getSummary(1L).total(), estado);
            ajustar("5", "up", "total_cost");
            assertEquals(new BigDecimal("1610.00"), servicio.getSummary(1L).total(), estado);
            ajustar("0", "down", "direct_cost");
            assertEquals(new BigDecimal("1572.85"), servicio.getSummary(1L).total(), estado);
            assertEquals(new BigDecimal("1572.85"), cotizacion.getTotal());
        }
    }

    /** Las que salieron antes de la migración 115 no traen reglas, solo sus montos. */
    @Test
    void lasEnviadasSinReglasGuardadasConservanSuTotal() {
        for (List<String> alEnviar : List.of(List.of("0", "down", "total_cost"), List.of("0", "down", "direct_cost"),
                List.of("5", "down", "total_cost"), List.of("10", "up", "direct_cost"), List.of("1", "nearest", "total_cost"))) {
            cotizacion.setStatus("borrador");
            ajustar(alEnviar.get(0), alEnviar.get(1), alEnviar.get(2));
            QuoteChargeDtos.Summary antes = servicio.getSummary(1L);

            cotizacion.setStatus("aprobada");
            cotizacion.setRoundingStep(null);
            cotizacion.setRoundingMode(null);
            cotizacion.setProfitBase(null);
            ajustar("50", "up", "direct_cost");
            assertEquals(antes.total(), servicio.getSummary(1L).total(), "salió con " + alEnviar);
            assertEquals(antes.profitAmount(), cotizacion.getProfitAmount(), "salió con " + alEnviar);

            // Las reglas quedan guardadas: el siguiente cambio tampoco la mueve.
            ajustar("100", "down", "total_cost");
            assertEquals(antes.total(), servicio.getSummary(1L).total(), "salió con " + alEnviar);
        }
    }

    @Test
    void siVuelveABorradorTomaLaConfiguracionDeHoy() {
        ajustar("5", "down", "total_cost");
        servicio.getSummary(1L);
        cotizacion.setStatus("enviada");
        ajustar("100", "up", "total_cost");
        assertEquals(new BigDecimal("1605.00"), servicio.getSummary(1L).total());
        cotizacion.setStatus("borrador");
        assertEquals(new BigDecimal("1700.00"), servicio.getSummary(1L).total());
    }

    @Test
    void unConceptoQuePasaAGastoOperativoNoMueveLoEnviado() {
        cotizacion.setOperatingExpenseMode("percent");
        cotizacion.setOperatingExpensePct(new BigDecimal("10"));
        QuoteChargeDtos.Summary alEnviar = servicio.getSummary(1L);
        cotizacion.setStatus("enviada");
        flete.setOperating(true);
        assertEquals(alEnviar, servicio.getSummary(1L));
        cotizacion.setStatus("borrador");
        assertNotEquals(alEnviar.total(), servicio.getSummary(1L).total());
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private void ajustar(String paso, String modo, String base) {
        ajustes.putAll(Map.of("quotes.rounding_step", paso, "quotes.rounding_mode", modo, "quotes.profit_base", base));
    }

    private static Quote cotizacion() {
        Quote q = new Quote();
        q.setId(1L);
        q.setCompanyId(7L);
        q.setStatus("borrador");
        q.setProfitCalcType("percent");
        q.setProfitValue(new BigDecimal("30"));
        QuoteItem linea = new QuoteItem();
        linea.setQuantity(BigDecimal.ONE);
        linea.setLineTotal(new BigDecimal("1003.33"));
        q.addItem(linea);
        return q;
    }

    private static ChargeCategory concepto(Long id, boolean operativo) {
        ChargeCategory c = new ChargeCategory();
        c.setId(id);
        c.setName("Flete");
        c.setOperating(operativo);
        return c;
    }

    private QuoteChargeService servicio() {
        QuoteCharge cargo = new QuoteCharge();
        cargo.setCompanyId(7L);
        cargo.setQuoteId(1L);
        cargo.setCategoryId(flete.getId());
        cargo.setValue(new BigDecimal("100"));
        Map<String, Function<Object[], Object>> datos = Map.of(
                "findByIdAndCompanyId", a -> Optional.of(cotizacion),
                "update", a -> a[0],
                "findByCompanyIdAndQuoteIdOrderBySortOrderAsc", a -> List.of(cargo),
                "findByCompanyIdOrderBySortOrderAsc", a -> List.of(flete),
                "findByCompanyIdAndQuoteId", a -> List.of(),
                "findByCompanyIdAndSettingKey", a -> Optional.ofNullable(ajustes.get((String) a[1])).map(QuoteFrozenTotalTest::ajuste));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        CompanySettingRepository settings = repo(CompanySettingRepository.class, datos);
        return new QuoteChargeService(repo(QuoteChargeRepository.class, datos), repo(ChargeCategoryRepository.class, datos),
                repo(QuoteRepository.class, datos), repo(Materials.class, datos), tenant, new TaxService(settings, tenant), settings, null);
    }

    private static CompanySetting ajuste(String valor) {
        CompanySetting s = new CompanySetting();
        s.setSettingValue(valor);
        return s;
    }

    private static <T> T repo(Class<T> tipo, Map<String, Function<Object[], Object>> datos) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> datos.get(m.getName()).apply(args)));
    }
}
