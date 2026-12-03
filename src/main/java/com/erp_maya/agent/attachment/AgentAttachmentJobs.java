package com.erp_maya.agent.attachment;

import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Borra cada hora las imágenes del chat del asistente que vencieron sin usarse. */
@Singleton
public class AgentAttachmentJobs {

    private static final Logger log = LoggerFactory.getLogger(AgentAttachmentJobs.class);

    private final AgentAttachmentService service;

    public AgentAttachmentJobs(AgentAttachmentService service) {
        this.service = service;
    }

    @Scheduled(fixedDelay = "1h", initialDelay = "6m")
    void limpiarVencidos() {
        try {
            int borrados = service.deleteExpired();
            if (borrados > 0) log.info("asistente: {} adjunto(s) vencido(s) borrados", borrados);
        } catch (Exception e) {
            log.error("no se pudieron borrar los adjuntos vencidos del asistente", e);
        }
    }
}
