package com.erp_maya.reports.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.settings.service.TaxService;
import com.erp_maya.dashboard.dto.DashboardDtos.TopProduct;
import com.erp_maya.dashboard.dto.DashboardDtos.TrendPoint;
import com.erp_maya.dashboard.repository.DashboardSaleItemRepository;
import com.erp_maya.dashboard.repository.DashboardSaleRepository;
import com.erp_maya.dashboard.service.RepartoDeVentas;
import com.erp_maya.reports.dto.ReportsDtos.BranchRow;
import com.erp_maya.reports.dto.ReportsDtos.CategoryMargin;
import com.erp_maya.reports.dto.ReportsDtos.PaymentRow;
import com.erp_maya.reports.dto.ReportsDtos.SalesBookRow;
import com.erp_maya.reports.dto.ReportsDtos.SalesDetailRow;
import com.erp_maya.reports.dto.ReportsDtos.SalesReport;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Reportería de ventas: totales, series, sucursal, método de pago, margen y libro de ventas. */
@Singleton
public class ReportsService {

    private static final ZoneId ZONE = ZoneId.systemDefault();

    private final DashboardSaleRepository sales;
    private final DashboardSaleItemRepository items;
    private final TaxService taxService;
    private final TenantContext tenant;

    public ReportsService(DashboardSaleRepository sales, DashboardSaleItemRepository items, TenantContext tenant,
                       TaxService taxService) {
        this.sales = sales;
        this.items = items;
        this.taxService = taxService;
        this.tenant = tenant;
    }

    private static BigDecimal bd(Object v) {
        return v != null ? (BigDecimal) v : BigDecimal.ZERO;
    }

    private static long lng(Object v) {
        return v != null ? ((Number) v).longValue() : 0L;
    }

    @Transactional
    public SalesReport salesReport(int days) {
        Long companyId = tenant.getCompanyId();
        LocalDate today = LocalDate.now(ZONE);
        Instant from = today.minusDays(days - 1L).atStartOfDay(ZONE).toInstant();

        // Acumula total y tickets por día (para serie y libro de ventas).
        Map<LocalDate, BigDecimal> totalByDay = new LinkedHashMap<>();
        Map<LocalDate, Long> countByDay = new LinkedHashMap<>();
        for (Object[] r : sales.amountsSince(companyId, from)) {
            LocalDate d = ((Instant) r[0]).atZone(ZONE).toLocalDate();
            totalByDay.merge(d, bd(r[1]), BigDecimal::add);
            // Una nota de crédito resta del total, pero no es un ticket.
            countByDay.merge(d, bd(r[1]).signum() < 0 ? 0L : 1L, Long::sum);
        }

        List<TrendPoint> trend = new ArrayList<>();
        List<SalesBookRow> salesBook = new ArrayList<>();
        BigDecimal totalSales = BigDecimal.ZERO;
        long totalTickets = 0;
        for (int i = days - 1; i >= 0; i--) {
            LocalDate d = today.minusDays(i);
            BigDecimal total = totalByDay.getOrDefault(d, BigDecimal.ZERO);
            long tickets = countByDay.getOrDefault(d, 0L);
            trend.add(new TrendPoint(d, total, tickets));
            if (tickets > 0 || total.signum() != 0) {
                // Usa la tasa vigente de la empresa. Limitación conocida: si la
                // tasa cambió, un período anterior se desglosaría con la nueva.
                // Lo exacto sería agrupar por sales.tax_rate, que ya se guarda.
                BigDecimal taxable = total.divide(taxService.grossFactor(), 2, RoundingMode.HALF_UP);
                salesBook.add(new SalesBookRow(d, tickets, taxable, total.subtract(taxable), total));
            }
            totalSales = totalSales.add(total);
            totalTickets += tickets;
        }
        BigDecimal avgTicket = totalTickets > 0
                ? totalSales.divide(BigDecimal.valueOf(totalTickets), 2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO;

        List<BranchRow> byBranch = sales.branchSalesWithCountSince(companyId, from).stream()
                .map(r -> new BranchRow((Long) r[0], (String) r[1], lng(r[2]), bd(r[3])))
                .toList();

        List<PaymentRow> byPayment = sales.paymentBreakdownSince(companyId, from).stream()
                .map(r -> new PaymentRow((String) r[0], bd(r[1])))
                .toList();

        List<TopProduct> topProducts = items.topProductsSince(companyId, from, Pageable.from(0, 10)).stream()
                .map(r -> new TopProduct((Long) r[0], (String) r[1], (String) r[2], bd(r[3]), bd(r[4])))
                .toList();

        List<CategoryMargin> byCategory = margenes(items.categoryMarginSince(companyId, from));

        // Subtotal e IVA se guardan siempre en positivo (ver la 045: el signo lo
        // pone signed_total). En un listado que se suma, una nota de credito
        // tiene que restar tambien en esas dos columnas.
        List<SalesDetailRow> salesDetail = sales.salesDetailSince(companyId, from).stream()
                .map(r -> {
                    BigDecimal total = bd(r[8]);
                    boolean resta = total.signum() < 0;
                    BigDecimal subtotal = bd(r[6]);
                    BigDecimal tax = bd(r[7]);
                    return new SalesDetailRow((Long) r[0], (String) r[1], (String) r[2], (Instant) r[3],
                            (String) r[4], (String) r[5],
                            resta ? subtotal.negate() : subtotal,
                            resta ? tax.negate() : tax,
                            total, (String) r[9], (String) r[10]);
                })
                .toList();

        return new SalesReport(totalSales, totalTickets, avgTicket, trend, byBranch, byPayment,
                topProducts, byCategory, salesBook, salesDetail);
    }

    /** Un renglón de margen: la categoría y si lo vendido tiene producto, y por tanto costo. */
    private record Grupo(@Nullable String categoria, boolean conCosto) {}

    /** Junta por categoría las filas de {@code categoryMarginSince}; las ventas suman lo mismo que el período. */
    static List<CategoryMargin> margenes(List<Object[]> filas) {
        List<RepartoDeVentas.Parte<Grupo>> partes = new ArrayList<>();
        Map<Grupo, BigDecimal> costos = new HashMap<>();
        for (Object[] f : filas) {
            Grupo g = new Grupo((String) f[2], f[1] != null);
            partes.add(new RepartoDeVentas.Parte<>(f[0], g, bd(f[3]), bd(f[5])));
            costos.merge(g, bd(f[4]), BigDecimal::add);
        }
        return RepartoDeVentas.porGrupo(partes).entrySet().stream()
                .map(e -> {
                    Grupo g = e.getKey();
                    BigDecimal s = e.getValue();
                    if (!g.conCosto()) return new CategoryMargin(g.categoria(), s, null, null, null);
                    BigDecimal cost = costos.get(g).setScale(2, RoundingMode.HALF_UP);
                    BigDecimal profit = s.subtract(cost);
                    BigDecimal marginPct = s.signum() != 0
                            ? profit.multiply(BigDecimal.valueOf(100)).divide(s, 2, RoundingMode.HALF_UP)
                            : BigDecimal.ZERO;
                    return new CategoryMargin(g.categoria(), s, cost, profit, marginPct);
                })
                .toList();
    }
}
