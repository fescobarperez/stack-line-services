package com.erp_maya.dashboard.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.dashboard.dto.DashboardDtos.CategorySales;
import com.erp_maya.dashboard.dto.DashboardDtos.PaymentSales;
import com.erp_maya.dashboard.dto.DashboardDtos.RecentTicket;
import com.erp_maya.dashboard.repository.DashboardSaleItemRepository;
import com.erp_maya.dashboard.repository.DashboardSaleRepository;
import com.erp_maya.dashboard.repository.DashboardStockRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Lo que arma el Dashboard con lo que devuelven las consultas. */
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

    @Test
    void losMetodosDePagoSalenDeTodasLasVentasDelRangoYNoDeLosTicketsRecientes() {
        DashboardSaleRepository ventas = vacio(DashboardSaleRepository.class, "paymentBreakdownSince", List.of(
                new Object[]{"credito", new BigDecimal("13104.00")}, new Object[]{"efectivo", new BigDecimal("156.01")}));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);

        var tablero = new DashboardService(ventas, vacio(DashboardSaleItemRepository.class, null, null),
                vacio(DashboardStockRepository.class, null, null), tenant).build(14);

        assertEquals(List.of(), tablero.recentTickets());
        assertEquals(List.of(new PaymentSales("credito", new BigDecimal("13104.00")),
                new PaymentSales("efectivo", new BigDecimal("156.01"))), tablero.paymentSales());
    }

    @Test
    void lasCategoriasIncluyenLoQueNoTieneProductoYSumanLoMismoQueLasVentas() {
        List<CategorySales> r = DashboardService.porCategoria(List.of(
                // Un avance de obra, sin producto.
                fila(1, null, "11200", "11200"),
                // Q 435.99 en líneas con un descuento general de Q 35.99.
                fila(2, "Hogar", "336", "400"), fila(2, "Iluminación", "99.99", "400"),
                fila(3, "Hogar", "-336", "-336")));

        assertEquals(Arrays.asList(null, "Iluminación", "Hogar"), r.stream().map(CategorySales::category).toList());
        assertEquals(List.of(new BigDecimal("11200.00"), new BigDecimal("91.74"), new BigDecimal("-27.74")),
                r.stream().map(CategorySales::total).toList());
        assertEquals(new BigDecimal("11264.00"), r.stream().map(CategorySales::total).reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void losCentavosDelRedondeoVanALaCategoriaMayor() {
        List<CategorySales> r = DashboardService.porCategoria(List.of(
                fila(1, "A", "10", "20"), fila(1, "B", "10", "20"), fila(1, "C", "10", "20")));

        assertEquals(new BigDecimal("20.00"), r.stream().map(CategorySales::total).reduce(BigDecimal.ZERO, BigDecimal::add));
        assertEquals(new BigDecimal("6.66"), r.get(0).total());
    }

    @Test
    void sinVentasNoHayCategorias() {
        assertEquals(List.of(), DashboardService.porCategoria(List.of()));
    }

    private static Object[] fila(long venta, String categoria, String lineas, String total) {
        return new Object[]{venta, categoria, new BigDecimal(lineas), new BigDecimal(total)};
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
