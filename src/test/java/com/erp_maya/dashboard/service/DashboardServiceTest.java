package com.erp_maya.dashboard.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.dashboard.dto.DashboardDtos.RecentTicket;
import com.erp_maya.dashboard.repository.DashboardSaleItemRepository;
import com.erp_maya.dashboard.repository.DashboardSaleRepository;
import com.erp_maya.dashboard.repository.DashboardStockRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Los tickets recientes del Dashboard dicen su estado FEL real. */
class DashboardServiceTest {

    @Test
    void cadaTicketLlevaElEstadoDeSuDteYSinDteVaNone() {
        DashboardSaleRepository ventas = vacio(DashboardSaleRepository.class, "recentTickets", List.of(
                ticket("T-1", "autorizado"), ticket("T-2", "anulado"), ticket("T-3", null)));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);

        List<RecentTicket> r = new DashboardService(ventas, vacio(DashboardSaleItemRepository.class, null, null),
                vacio(DashboardStockRepository.class, null, null), tenant).build(14).recentTickets();

        assertEquals(List.of("autorizado", "anulado", "none"), r.stream().map(RecentTicket::felStatus).toList());
    }

    @Test
    void unaNotaDeCreditoRestaDelDiaPeroNoEsUnTicket() {
        Instant ahora = Instant.now();
        DashboardSaleRepository ventas = vacio(DashboardSaleRepository.class, "amountsSince", List.of(
                new Object[]{ahora, new BigDecimal("400")}, new Object[]{ahora, new BigDecimal("200")},
                new Object[]{ahora, new BigDecimal("-99.99")}));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);

        var serie = new DashboardService(ventas, vacio(DashboardSaleItemRepository.class, null, null),
                vacio(DashboardStockRepository.class, null, null), tenant).build(7).salesTrend();

        var hoy = serie.get(serie.size() - 1);
        assertEquals(new BigDecimal("500.01"), hoy.total());
        assertEquals(2, hoy.tickets());
    }

    private static Object[] ticket(String doc, String fel) {
        return new Object[]{doc, Instant.parse("2026-12-23T15:00:00Z"), "Central", "efectivo", new BigDecimal("10"), fel};
    }

    /** Un repositorio que no trae nada, salvo lo que se le diga para un método. */
    private static <T> T vacio(Class<T> tipo, String metodo, List<Object[]> filas) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo},
                (proxy, m, args) -> m.getName().equals(metodo) ? filas : List.of()));
    }
}
