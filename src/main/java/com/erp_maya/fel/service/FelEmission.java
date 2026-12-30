package com.erp_maya.fel.service;

import com.erp_maya.fel.digifact.DigifactClient;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;

/**
 * Habla con el certificador: envía lo que está por certificar y anula lo certificado. Las llamadas van
 * fuera de toda transacción propia; lo que pasó lo guarda {@link FelOutbox}.
 */
@Singleton
public class FelEmission {

    private static final Logger LOG = LoggerFactory.getLogger(FelEmission.class);
    private static final Duration ESPERA = Duration.ofSeconds(12);
    private static final long PAUSA_MS = 250;

    private final FelOutbox bandeja;
    private final FelSettingsService settings;
    private final DigifactClient digifact;

    public FelEmission(FelOutbox bandeja, FelSettingsService settings, DigifactClient digifact) {
        this.bandeja = bandeja;
        this.settings = settings;
        this.digifact = digifact;
    }

    /**
     * Envía un documento si está pendiente y nadie más lo está enviando. No lanza: lo que pase queda en el documento.
     *
     * @return false si no se pudo hablar con el certificador, y no tiene caso intentar con otro ahora
     */
    public boolean enviar(Long id) {
        FelOutbox.Envio e = bandeja.tomar(id).orElse(null);
        if (e == null) return true;
        try {
            bandeja.certificado(id, digifact.certificar(credenciales(e.companyId(), e.modo()), e.dte()));
            return true;
        } catch (DigifactClient.RechazadoException x) {
            LOG.warn("El DTE {} de la empresa {} fue rechazado: {}", id, e.companyId(), x.getMessage());
            bandeja.rechazado(id, x.getMessage());
            return true;
        } catch (DigifactClient.NoEnviadoException x) {
            LOG.warn("El DTE {} de la empresa {} no salió: {}", id, e.companyId(), x.getMessage());
            bandeja.reintentar(id, x.getMessage(), e.sinRespuestaAntes());
            return false;
        } catch (RuntimeException x) {
            // Pudo quedar certificado: se reintenta con la misma referencia, que es lo que evita la segunda factura.
            boolean deEllos = x instanceof DigifactClient.DigifactException;
            LOG.warn("No se sabe si el DTE {} de la empresa {} se certificó: {}", id, e.companyId(), x.getMessage(), deEllos ? null : x);
            bandeja.reintentar(id, deEllos ? x.getMessage() : "No se pudo guardar la respuesta del certificador.", true);
            return false;
        }
    }

    /** Lo envía, o espera a quien ya lo esté enviando, para poder contestar cómo quedó. */
    public FelOutbox.Estado enviarYEsperar(Long id) {
        Instant fin = Instant.now().plus(ESPERA);
        enviar(id);
        FelOutbox.Estado s = bandeja.estado(id);
        while (s.enviando() && Instant.now().isBefore(fin)) {
            try {
                Thread.sleep(PAUSA_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return s;
            }
            s = bandeja.estado(id);
        }
        return s;
    }

    /**
     * Anula ante la SAT un DTE autorizado. Queda anotado aunque después falle lo que se estaba haciendo:
     * al repetirlo ya no se pide otra vez.
     *
     * @throws IllegalStateException si el certificador no lo anuló
     */
    public void anular(FelOutbox.Estado d, String motivo) {
        String xml;
        try {
            xml = digifact.anular(credenciales(d.companyId(), d.modo()), d.autorizacion(), d.receptor(), d.emitido(), motivo)
                    .orElse(null);
        } catch (DigifactClient.DigifactException e) {
            throw new IllegalStateException("No se anuló: la factura sigue vigente en la SAT. " + e.getMessage(), e);
        }
        bandeja.anulado(d.id(), motivo, xml);
    }

    /** La representación gráfica que da el certificador. */
    public byte[] pdf(FelOutbox.Estado d) {
        try {
            return digifact.pdf(credenciales(d.companyId(), d.modo()), d.autorizacion());
        } catch (DigifactClient.DigifactException e) {
            throw new IllegalStateException(e.getMessage(), e);
        }
    }

    private DigifactClient.Credenciales credenciales(Long companyId, String modo) {
        FelSettingsService.Credenciales c;
        try {
            c = settings.credenciales(companyId).orElseThrow(() -> new DigifactClient.NoEnviadoException(
                    "El certificador de la empresa está inactivo o le falta la contraseña. Lo revisa Stackline."));
        } catch (IllegalStateException e) {
            throw new DigifactClient.NoEnviadoException("No se pudo leer la contraseña del certificador. Lo revisa Stackline.", e);
        }
        if (!c.ambiente().equals(modo)) {
            throw new DigifactClient.NoEnviadoException("El documento es de " + modo + " y la empresa está en " + c.ambiente() + ".");
        }
        return new DigifactClient.Credenciales(c.url(), c.nitEmisor(), c.usuario(), c.clave());
    }
}
