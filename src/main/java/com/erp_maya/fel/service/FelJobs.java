package com.erp_maya.fel.service;

import io.micronaut.context.annotation.Value;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.Scheduled;
import io.micronaut.transaction.annotation.TransactionalEventListener;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;

/** Cuándo se envían los DTE: al confirmarse la venta y, si no se pudo, hasta que se pueda. */
@Singleton
public class FelJobs {

    private static final Logger LOG = LoggerFactory.getLogger(FelJobs.class);
    private static final int POR_CICLO = 50;

    /** Hay un DTE por certificar. Se publica dentro de la transacción que lo guarda. */
    public record PorCertificar(Long documentId) {}

    private final FelEmission emision;
    private final FelOutbox bandeja;
    private final ExecutorService hilos;
    private final boolean activos;

    public FelJobs(FelEmission emision, FelOutbox bandeja, @Named(TaskExecutors.BLOCKING) ExecutorService hilos,
                   @Value("${erp.fel.retry.enabled:true}") boolean activos) {
        this.emision = emision;
        this.bandeja = bandeja;
        this.hilos = hilos;
        this.activos = activos;
    }

    /** Ya con la venta guardada, y en otro hilo: la caja no espera al certificador para terminar de cobrar. */
    @TransactionalEventListener
    void alConfirmar(PorCertificar e) {
        hilos.execute(() -> {
            try {
                emision.enviar(e.documentId());
            } catch (RuntimeException x) {
                LOG.error("No se pudo enviar el DTE {}; lo retoma el siguiente ciclo", e.documentId(), x);
            }
        });
    }

    @Scheduled(fixedDelay = "15s", initialDelay = "30s")
    void reintentar() {
        if (!activos) return;
        try {
            reintentarPendientes();
        } catch (Exception e) {
            LOG.error("falló el ciclo de DTE pendientes", e);
        }
    }

    /** Un ciclo: lo que ya toca, una vez cada uno. */
    public void reintentarPendientes() {
        Set<Long> sinConexion = new HashSet<>();
        for (FelOutbox.Estado d : bandeja.porEnviar(POR_CICLO)) {
            // Si la empresa no pudo con uno, los demás esperarían lo mismo: siguen en el próximo ciclo.
            if (sinConexion.contains(d.companyId())) continue;
            try {
                if (!emision.enviar(d.id())) sinConexion.add(d.companyId());
            } catch (RuntimeException e) {
                LOG.error("No se pudo enviar el DTE {}; siguen los demás", d.id(), e);
            }
        }
    }
}
