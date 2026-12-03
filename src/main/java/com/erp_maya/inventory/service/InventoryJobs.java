package com.erp_maya.inventory.service;

import io.micronaut.context.annotation.Value;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Procesos periódicos del inventario: el resumen diario de alertas por WhatsApp. */
@Singleton
public class InventoryJobs {

    private static final Logger log = LoggerFactory.getLogger(InventoryJobs.class);

    private final InventoryAlertNotifier avisos;
    private final boolean activos;

    public InventoryJobs(InventoryAlertNotifier avisos,
                         @Value("${erp.inventory.alerts.whatsapp-job.enabled:true}") boolean activos) {
        this.avisos = avisos;
        this.activos = activos;
    }

    /** Cada empresa elige la hora; basta revisar cada 15 minutos. */
    @Scheduled(fixedDelay = "15m", initialDelay = "4m")
    void avisosWhatsapp() {
        if (!activos) return;
        try {
            avisos.enviarPendientes();
        } catch (Exception e) {
            log.error("falló el ciclo de avisos de inventario por WhatsApp", e);
        }
    }
}
