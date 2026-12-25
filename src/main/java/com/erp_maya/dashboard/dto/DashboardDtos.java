package com.erp_maya.dashboard.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/** Respuesta agregada del Dashboard general (métricas + series + tablas). */
public final class DashboardDtos {

    private DashboardDtos() {}

    @Serdeable
    public record Kpis(BigDecimal salesToday, long ticketsToday, BigDecimal avgTicket, long lowStockCount) {}

    @Serdeable
    public record TrendPoint(LocalDate date, BigDecimal total, long tickets) {}

    @Serdeable
    public record TopProduct(Long productId, String sku, String name, BigDecimal quantity, BigDecimal total) {}

    /** {@code category} es null en lo vendido sin categoría (renglones de texto libre). */
    @Serdeable
    public record CategorySales(@Nullable String category, BigDecimal total) {}

    @Serdeable
    public record BranchSales(Long branchId, String name, BigDecimal total) {}

    /** Ventas del rango por método de pago, con las notas de crédito restadas: suman lo mismo que la serie. */
    @Serdeable
    public record PaymentSales(String method, BigDecimal total) {}

    @Serdeable
    public record LowStockItem(Long productId, String sku, String name, BigDecimal stock, BigDecimal minStock) {}

    /** {@code felStatus}: estado del último DTE de la venta, o {@code none} si no tiene. */
    @Serdeable
    public record RecentTicket(String docNumber, Instant saleDate, String branch, String paymentMethod, BigDecimal total,
                               String felStatus) {}

    @Serdeable
    public record Dashboard(Kpis kpis, List<TrendPoint> salesTrend, List<TopProduct> topProducts,
                            List<CategorySales> salesByCategory, List<BranchSales> branchSales,
                            List<PaymentSales> paymentSales, List<LowStockItem> lowStock,
                            List<RecentTicket> recentTickets) {}
}
