package com.erp_maya.notification.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.service.InventoryAlertService;
import com.erp_maya.notification.dto.NotificationDtos.Notification;
import com.erp_maya.notification.repository.NotifPurchaseRepository;
import com.erp_maya.receivable.dto.AgingDtos.InvoiceRow;
import com.erp_maya.receivable.service.ReceivableAgingService;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Notificaciones derivadas: alertas calculadas al momento (stock bajo, CxC vencida,
 * OCs pendientes). No hay tabla; el estado leído/no leído lo maneja el cliente.
 */
@Singleton
public class NotificationService {

    private final InventoryAlertService inventoryAlerts;
    private final ReceivableAgingService aging;
    private final NotifPurchaseRepository purchases;
    private final TenantContext tenant;

    public NotificationService(InventoryAlertService inventoryAlerts, ReceivableAgingService aging,
                               NotifPurchaseRepository purchases, TenantContext tenant) {
        this.inventoryAlerts = inventoryAlerts;
        this.aging = aging;
        this.purchases = purchases;
        this.tenant = tenant;
    }

    /** Tipo de alerta de inventario → tipo de notificación, título y detalle. «attention» queda solo en la pantalla. */
    private static final String[][] ALERTAS_INVENTARIO = {
            {"expired", "lot_expired", "%d lote(s) vencido(s) con existencia", "Dalos de baja en Inventario → Alertas"},
            {"expiring", "expiry", "%d lote(s) vencen pronto", "Úsalos primero o planifica su salida"},
            {"below_min", "stock_low", "%d producto(s) bajo el mínimo", "Revisa por sucursal y consultorio"},
            {"reorder", "stock_reorder", "%d producto(s) en punto de reorden", "Es momento de pedir o reabastecer"},
    };

    private static BigDecimal bd(Object v) {
        return v != null ? (BigDecimal) v : BigDecimal.ZERO;
    }

    private static String money(BigDecimal v) {
        return "Q " + v.setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
    }

    @Transactional
    public List<Notification> list() {
        Long companyId = tenant.getCompanyId();
        Instant now = Instant.now();
        List<Notification> out = new ArrayList<>();

        // Inventario: una línea por tipo de alerta, no una por producto; el
        // detalle está en Inventario → Alertas. El id lleva la fecha y la
        // cantidad: si cambia, vuelve a salir como no leída.
        StockDtos.AlertReport inventario = inventoryAlerts.alerts();
        String hoy = java.time.LocalDate.now(java.time.ZoneId.of("America/Guatemala")).toString();
        for (String[] t : ALERTAS_INVENTARIO) {
            long n = inventario.summary().getOrDefault(t[0], 0L);
            if (n <= 0) continue;
            out.add(new Notification("inv-" + t[0] + "-" + hoy + "-" + n, t[1],
                    String.format(t[2], n), t[3], "inventory?tab=alertas", now));
        }

        // CxC vencida
        for (InvoiceRow inv : aging.aging().invoices()) {
            if (inv.daysOverdue() > 0) {
                out.add(new Notification("cxc-" + inv.saleId(), "cxc", "Cobro vencido: " + inv.clientName(),
                        "Saldo " + money(inv.outstanding()) + " · " + inv.daysOverdue() + " días vencido",
                        "cxc", now));
            }
        }

        // Órdenes de compra pendientes
        for (Object[] r : purchases.pending(companyId)) {
            out.add(new Notification("po-" + r[0], "po_pending", "OC pendiente: " + r[1],
                    "Proveedor " + (r[2] != null ? r[2] : "—"), "purchases", now));
        }

        return out;
    }
}
