package com.erp_maya.project.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.domain.ProjectCost;
import com.erp_maya.project.domain.ProjectQuote;
import com.erp_maya.project.dto.ProjectDtos;
import com.erp_maya.project.repository.ProjectQuoteRepository;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.quote.domain.QuoteCharge;
import com.erp_maya.quote.repository.QuoteChargeRepository;
import com.erp_maya.quote.repository.QuoteRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Costo contra contratado para la campana. QuoteChargeService va en null: pedirle el resumen guardaría la cotización. */
class ProjectCostProgressTest {

    @Test
    void comparaLoGastadoConLasCotizacionesAprobadasDeLosAbiertos() {
        Map<Long, Quote> cotizaciones = Map.of(10L, cotizacion(10L, "aprobada", "1000"), 11L, cotizacion(11L, "borrador", "9999"));
        Map<String, Function<Object[], Object>> datos = Map.of(
                "findByCompanyIdOrderByIdDesc", a -> List.of(proyecto(1L, "open", "500"), proyecto(2L, "draft", "900"),
                        proyecto(3L, "open", "0"), proyecto(4L, "open", "700")),
                "findByCompanyIdAndProjectId", a -> a[1].equals(1L) ? List.of(enlace(10L), enlace(11L)) : List.of(),
                "findByIdAndCompanyId", a -> Optional.ofNullable(cotizaciones.get((Long) a[0])),
                "findByCompanyIdAndQuoteIdOrderBySortOrderAsc", a -> List.of(cargo(a[1].equals(10L) ? "50" : "77")),
                "findByProjectIdOrderByCostDateDesc", a -> a[0].equals(1L) ? List.of(costo("300"), costo("200")) : List.of());
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        ProjectService s = new ProjectService(repo(ProjectRepositories.Projects.class, datos), repo(ProjectRepositories.Costs.class, datos),
                null, repo(QuoteRepository.class, datos), repo(ProjectQuoteRepository.class, datos), repo(QuoteChargeRepository.class, datos),
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, tenant);

        List<ProjectDtos.CostProgress> l = s.costProgress();

        // El 1 usa su cotización aprobada y no su campo; el 2 no está abierto; el 3 no tiene contra qué comparar.
        assertEquals(List.of(1L, 4L), l.stream().map(ProjectDtos.CostProgress::id).toList());
        assertEquals(new BigDecimal("1000"), l.get(0).contracted());
        assertEquals(new BigDecimal("550"), l.get(0).executed());
        assertEquals(new BigDecimal("700"), l.get(1).contracted());
        assertEquals(0, l.get(1).executed().signum());
    }

    private static <T> T repo(Class<T> tipo, Map<String, Function<Object[], Object>> datos) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> datos.get(m.getName()).apply(args)));
    }

    private static Project proyecto(Long id, String estado, String contratado) {
        Project p = new Project();
        p.setId(id);
        p.setCompanyId(7L);
        p.setCode("PRY-" + id);
        p.setStatus(estado);
        p.setContractedAmount(new BigDecimal(contratado));
        return p;
    }

    private static Quote cotizacion(Long id, String estado, String total) {
        Quote q = new Quote();
        q.setId(id);
        q.setStatus(estado);
        q.setTotal(new BigDecimal(total));
        return q;
    }

    private static ProjectQuote enlace(Long quoteId) {
        ProjectQuote e = new ProjectQuote();
        e.setQuoteId(quoteId);
        return e;
    }

    private static QuoteCharge cargo(String monto) {
        QuoteCharge c = new QuoteCharge();
        c.setComputedAmount(new BigDecimal(monto));
        return c;
    }

    private static ProjectCost costo(String monto) {
        ProjectCost c = new ProjectCost();
        c.setAmount(new BigDecimal(monto));
        return c;
    }
}
