package com.erp_maya.nav.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.service.FelService;
import com.erp_maya.inventory.service.InventoryAlertService;
import com.erp_maya.nav.dto.NavCounters;
import com.erp_maya.nav.repository.NavCounterRepository;
import com.erp_maya.receivable.service.ReceivableAgingService;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

/**
 * Contadores del menú lateral. Stock bajo y CxC vencidas reutilizan la lógica
 * del Dashboard y de Cuentas por Cobrar para que el número del menú coincida
 * con lo que muestra la pantalla.
 */
@Singleton
public class NavCounterService {

    private static final ZoneId ZONE = ZoneId.systemDefault();

    /** Lo que se le da a una factura para salir antes de contarla como pendiente. */
    public static final Duration EN_CAMINO = Duration.ofMinutes(10);

    private final NavCounterRepository repo;
    private final InventoryAlertService inventoryAlerts;
    private final ReceivableAgingService aging;
    private final FelService fel;
    private final TenantContext tenant;

    public NavCounterService(NavCounterRepository repo, InventoryAlertService inventoryAlerts,
                             ReceivableAgingService aging, FelService fel, TenantContext tenant) {
        this.repo = repo;
        this.inventoryAlerts = inventoryAlerts;
        this.aging = aging;
        this.fel = fel;
        this.tenant = tenant;
    }

    @Transactional
    public NavCounters counters() {
        Long companyId = tenant.getCompanyId();
        LocalDate today = LocalDate.now(ZONE);
        Instant reciente = Instant.now().minus(EN_CAMINO);
        long cxc = aging.aging().invoices().stream().filter(r -> r.daysOverdue() > 0).count();
        return new NavCounters(
                repo.ventasSinFel(companyId, reciente),
                repo.notasSinFel(companyId, reciente),
                // Lo mismo que cuenta Inventario → Alertas: vencidos, por
                // vencer, bajo mínimo y en punto de reorden.
                inventoryAlerts.alerts().actionable(),
                repo.ordenesAbiertas(companyId),
                repo.trasladosAbiertos(companyId),
                repo.cotizacionesParaAsesor(companyId),
                cxc,
                repo.facturasProveedorVencidas(companyId, today),
                fel.modo());
    }
}
