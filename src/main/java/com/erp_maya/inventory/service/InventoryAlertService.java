package com.erp_maya.inventory.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.inventory.domain.ProductStock;
import com.erp_maya.inventory.domain.ProductStockLevel;
import com.erp_maya.inventory.domain.StockLocation;
import com.erp_maya.inventory.domain.StockLot;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.repository.ProductStockLevelRepository;
import com.erp_maya.inventory.repository.ProductStockRepository;
import com.erp_maya.inventory.repository.StockLocationRepository;
import com.erp_maya.inventory.repository.StockMovementRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Alertas de inventario, calculadas al momento (no se guardan).
 *
 * Vencimiento, por lote con existencia y por sucursal/ubicación:
 *  - expired: vencido;
 *  - expiring: vence en los días «críticos» o menos (rojo);
 *  - attention: vence en los días «de atención» o menos (amarillo).
 * Los días son los del insumo (products.expiry_*_days) o, si no tiene, los de
 * la empresa (Configuración → Inventario).
 *
 * Mínimo, por producto, sucursal y ubicación (product_stock_levels), contra lo
 * disponible ahí (sin lotes vencidos, en cuarentena ni retirados):
 *  - below_min: debajo del mínimo;
 *  - reorder: debajo del punto de reorden, pero no del mínimo. Reponer hasta
 *    el punto de reorden (lo que sugiere la pantalla) quita la alerta.
 * Un producto sin mínimos por ubicación conserva su mínimo general contra la
 * suma de todas las sucursales, como antes.
 *
 * Todo lo que no es «attention» pide acción: es el número del menú.
 */
@Singleton
public class InventoryAlertService {

    public static final String CRITICAL_DAYS_KEY = "inventory.expiry_critical_days";
    public static final String WARNING_DAYS_KEY = "inventory.expiry_warning_days";
    static final int DEFAULT_CRITICAL = 30;
    static final int DEFAULT_WARNING = 90;

    /** El orden en que se muestran: primero lo más urgente. */
    static final List<String> TIPOS = List.of("expired", "expiring", "below_min", "reorder", "attention");

    private final ProductStockRepository stock;
    private final ProductStockLevelRepository levels;
    private final StockLocationRepository locations;
    private final StockMovementRepository movements;
    private final ProductRepository products;
    private final BranchRepository branches;
    private final CompanySettingRepository settings;
    private final TenantContext tenant;

    public InventoryAlertService(ProductStockRepository stock, ProductStockLevelRepository levels,
                                 StockLocationRepository locations, StockMovementRepository movements,
                                 ProductRepository products, BranchRepository branches,
                                 CompanySettingRepository settings, TenantContext tenant) {
        this.stock = stock;
        this.levels = levels;
        this.locations = locations;
        this.movements = movements;
        this.products = products;
        this.branches = branches;
        this.settings = settings;
        this.tenant = tenant;
    }

    @Transactional
    public StockDtos.AlertReport alerts() {
        return alertsFor(tenant.getCompanyId());
    }

    /** Las alertas de una empresa, sin request (los avisos programados). */
    @Transactional
    public StockDtos.AlertReport alertsFor(Long companyId) {
        LocalDate hoy = StockService.hoy();
        int criticoEmpresa = dias(companyId, CRITICAL_DAYS_KEY, DEFAULT_CRITICAL);
        int atencionEmpresa = Math.max(criticoEmpresa, dias(companyId, WARNING_DAYS_KEY, DEFAULT_WARNING));

        List<ProductStock> saldos = stock.saldos(companyId);
        List<StockDtos.AlertItem> items = new ArrayList<>();

        // Vencimientos: un aviso por lote, sucursal y ubicación con existencia.
        for (ProductStock ps : saldos) {
            StockLot l = ps.getLot();
            if (l == null || l.getExpiry() == null || ps.getQuantity().signum() <= 0) continue;
            Product p = ps.getProduct();
            int critico = p.getExpiryCriticalDays() != null ? p.getExpiryCriticalDays() : criticoEmpresa;
            int atencion = Math.max(critico, p.getExpiryWarningDays() != null ? p.getExpiryWarningDays() : atencionEmpresa);
            long dias = StockService.dias(l.getExpiry(), hoy);
            String tipo = dias < 0 ? "expired" : dias <= critico ? "expiring" : dias <= atencion ? "attention" : null;
            if (tipo == null) continue;
            StockLocation loc = ps.getLocation();
            items.add(new StockDtos.AlertItem(
                    tipo + ":" + l.getId() + ":" + ps.getBranch().getId() + ":" + (loc == null ? 0 : loc.getId()),
                    tipo, "attention".equals(tipo) ? "warning" : "danger",
                    p.getId(), p.getSku(), p.getName(), p.getUnit(),
                    ps.getBranch().getId(), ps.getBranch().getName(),
                    loc == null ? null : loc.getId(), loc == null ? null : loc.getName(),
                    l.getId(), l.getCode(), l.getExpiry(), dias, ps.getQuantity(), null, null));
        }

        // Mínimos por ubicación.
        List<ProductStockLevel> niveles = levels.findByCompanyId(companyId);
        Set<Long> conNiveles = new HashSet<>();
        if (!niveles.isEmpty()) {
            Map<Long, List<ProductStock>> saldosPorProducto = saldos.stream()
                    .collect(Collectors.groupingBy(ps -> ps.getProduct().getId()));
            Set<Long> ids = niveles.stream().map(ProductStockLevel::getProductId).collect(Collectors.toSet());
            Map<Long, Product> productos = products.findByCompanyIdAndIdIn(companyId, ids).stream()
                    .collect(Collectors.toMap(Product::getId, Function.identity()));
            Map<Long, String> sucursales = branches.findByCompanyId(companyId).stream()
                    .collect(Collectors.toMap(Branch::getId, Branch::getName));
            Map<Long, String> ubicaciones = new HashMap<>();
            locations.todas(companyId).forEach(l -> ubicaciones.put(l.getId(), l.getName()));
            for (ProductStockLevel n : niveles) {
                Product p = productos.get(n.getProductId());
                if (p == null || !StockService.tracksStock(p)) continue;
                conNiveles.add(p.getId());
                BigDecimal hay = StockService.disponibleEn(saldosPorProducto.getOrDefault(p.getId(), List.of()),
                        p, n.getBranchId(), n.getLocationId(), hoy);
                String tipo = tipoDeMinimo(hay, n.getMinQty(), n.getReorderQty());
                if (tipo == null) continue;
                items.add(new StockDtos.AlertItem(
                        tipo + ":" + p.getId() + ":" + n.getBranchId() + ":" + (n.getLocationId() == null ? 0 : n.getLocationId()),
                        tipo, "below_min".equals(tipo) ? "danger" : "warning",
                        p.getId(), p.getSku(), p.getName(), p.getUnit(),
                        n.getBranchId(), sucursales.get(n.getBranchId()),
                        n.getLocationId(), n.getLocationId() == null ? null : ubicaciones.get(n.getLocationId()),
                        null, null, null, null, hay, n.getMinQty(), n.getReorderQty()));
            }
        }

        // Mínimo general, para los productos sin mínimos por ubicación.
        Map<Long, BigDecimal> totales = new HashMap<>();
        for (ProductStock ps : saldos) {
            if (StockService.usableSolo(ps, hoy)) totales.merge(ps.getProduct().getId(), ps.getQuantity(), BigDecimal::add);
        }
        for (Product p : products.conMinimoGeneral(companyId)) {
            if (conNiveles.contains(p.getId())) continue;
            BigDecimal hay = totales.getOrDefault(p.getId(), BigDecimal.ZERO);
            if (hay.compareTo(p.getMinStock()) >= 0) continue;
            items.add(new StockDtos.AlertItem("below_min:" + p.getId() + ":0:0", "below_min", "danger",
                    p.getId(), p.getSku(), p.getName(), p.getUnit(), null, null, null, null,
                    null, null, null, null, hay, p.getMinStock(), null));
        }

        items.sort(Comparator.comparing((StockDtos.AlertItem a) -> TIPOS.indexOf(a.type()))
                .thenComparing(StockDtos.AlertItem::daysLeft, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StockDtos.AlertItem::productName, Comparator.nullsLast(Comparator.naturalOrder())));

        Map<String, Long> resumen = new LinkedHashMap<>();
        TIPOS.forEach(t -> resumen.put(t, 0L));
        items.forEach(a -> resumen.merge(a.type(), 1L, Long::sum));
        long accionables = items.stream().filter(a -> !"attention".equals(a.type())).count();
        return new StockDtos.AlertReport(resumen, accionables, items);
    }

    /**
     * Qué reponer (ver {@link StockDtos.ReorderRow}): las alertas de mínimo
     * con la cantidad sugerida y el consumo de los últimos `days` días (30 si
     * no se indica). Primero lo bajo el mínimo y lo que menos días alcanza.
     */
    @Transactional
    public List<StockDtos.ReorderRow> reorder(@Nullable Integer days) {
        int d = ReorderRules.dias(days);
        List<StockDtos.AlertItem> faltan = alerts().items().stream()
                .filter(a -> "below_min".equals(a.type()) || "reorder".equals(a.type())).toList();
        if (faltan.isEmpty()) return List.of();
        Set<Long> ids = faltan.stream().map(StockDtos.AlertItem::productId).collect(Collectors.toSet());
        List<StockMovement> movs = movements.desde(tenant.getCompanyId(), Instant.now().minus(d, ChronoUnit.DAYS),
                ReorderRules.CONSUMO, ids);

        List<StockDtos.ReorderRow> filas = new ArrayList<>();
        for (StockDtos.AlertItem a : faltan) {
            BigDecimal consumo = movs.stream()
                    .filter(m -> m.getProduct().getId().equals(a.productId()))
                    .filter(m -> ReorderRules.enAlcance(a.branchId(), a.locationId(), m.getBranch().getId(),
                            m.getLocation() == null ? null : m.getLocation().getId()))
                    .map(StockMovement::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add)
                    .negate().max(BigDecimal.ZERO);
            filas.add(new StockDtos.ReorderRow(a.type(), a.productId(), a.sku(), a.productName(), a.unit(),
                    a.branchId(), a.branchName(), a.locationId(), a.locationName(), a.quantity(),
                    a.minQty(), a.reorderQty(), ReorderRules.sugerido(a.quantity(), a.minQty(), a.reorderQty()),
                    consumo, d, ReorderRules.cobertura(a.quantity(), consumo, d)));
        }
        filas.sort(Comparator.comparing((StockDtos.ReorderRow r) -> "below_min".equals(r.type()) ? 0 : 1)
                .thenComparing(StockDtos.ReorderRow::coverageDays, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(StockDtos.ReorderRow::productName, Comparator.nullsLast(Comparator.naturalOrder())));
        return filas;
    }

    /** below_min si no alcanza el mínimo; reorder si no alcanza el punto de reorden; null si está bien. */
    static String tipoDeMinimo(BigDecimal hay, BigDecimal minimo, BigDecimal reorden) {
        if (minimo != null && minimo.signum() > 0 && hay.compareTo(minimo) < 0) return "below_min";
        if (reorden != null && reorden.signum() > 0 && hay.compareTo(reorden) < 0) return "reorder";
        return null;
    }

    private int dias(Long companyId, String key, int porDefecto) {
        return settings.findByCompanyIdAndSettingKey(companyId, key)
                .map(s -> s.getSettingValue() == null ? "" : s.getSettingValue().trim())
                .filter(v -> v.matches("\\d{1,4}"))
                .map(Integer::parseInt)
                .orElse(porDefecto);
    }
}
