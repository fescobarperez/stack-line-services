package com.erp_maya.invoice.service;

import com.erp_maya.invoice.domain.CompanyInvoiceLogo;
import com.erp_maya.invoice.repository.CompanyInvoiceLogoRepository;
import com.erp_maya.upload.LogoDownloader;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.transaction.annotation.TransactionalEventListener;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

/**
 * El logo de la empresa para sus facturas. Se baja una vez y se guarda en la base: la caja no sale
 * a internet para cobrar, y una factura vieja conserva el que tenía aunque después suban otro.
 */
@Singleton
public class InvoiceLogos {

    public static final String KEY = "company.logo_url";

    public static final String OK = "ok";
    /** La empresa no ha subido uno. */
    public static final String MISSING = "missing";
    /** Está en un formato que el PDF no lee: SVG o WEBP. */
    public static final String UNREADABLE = "unreadable";
    /** No se pudo bajar; se vuelve a intentar. */
    public static final String UNAVAILABLE = "unavailable";

    private static final Logger LOG = LoggerFactory.getLogger(InvoiceLogos.class);
    /** Tres veces lo más grande que sale en el papel: nítido impreso y sin cargar cada factura. */
    private static final int MAX_ANCHO = 600;
    private static final int MAX_ALTO = 240;
    private static final Duration ESPERA = Duration.ofMinutes(1);

    /** El logo cambió o falta bajarlo. Se publica dentro de la transacción que lo nota. */
    public record PorBajar(Long companyId) {}

    /** @param logo solo si `state` es {@link #OK} */
    public record Actual(String state, @Nullable CompanyInvoiceLogo logo) {}

    private final CompanyInvoiceLogoRepository logos;
    private final InvoiceIssuers empresa;
    private final LogoDownloader descargas;
    private final ApplicationEventPublisher<PorBajar> eventos;
    private final ExecutorService hilos;
    /** Los que no se pudieron bajar hace poco, para no hacer esperar en cada intento. */
    private final Map<String, Instant> fallidos = new ConcurrentHashMap<>();

    public InvoiceLogos(CompanyInvoiceLogoRepository logos, InvoiceIssuers empresa, LogoDownloader descargas,
                        ApplicationEventPublisher<PorBajar> eventos, @Named(TaskExecutors.BLOCKING) ExecutorService hilos) {
        this.logos = logos;
        this.empresa = empresa;
        this.descargas = descargas;
        this.eventos = eventos;
        this.hilos = hilos;
    }

    /** El que lleva una venta de este momento: solo de la base. Si falta, esta sale sin logo y se baja para la siguiente. */
    @Nullable Long paraVender(Long companyId) {
        String url = empresa.ajuste(companyId, KEY);
        if (url == null) return null;
        Optional<CompanyInvoiceLogo> guardado = logos.findByCompanyIdAndSourceUrl(companyId, url);
        if (guardado.isEmpty()) eventos.publishEvent(new PorBajar(companyId));
        return guardado.filter(CompanyInvoiceLogo::legible).map(CompanyInvoiceLogo::getId).orElse(null);
    }

    /** El configurado hoy, bajándolo si hace falta: no se llama desde una venta ni dentro de una transacción. */
    public Actual actual(Long companyId) {
        String url = empresa.ajuste(companyId, KEY);
        if (url == null) return new Actual(MISSING, null);
        CompanyInvoiceLogo logo = logos.findByCompanyIdAndSourceUrl(companyId, url).orElse(null);
        if (logo == null) logo = bajar(companyId, url);
        if (logo == null) return new Actual(UNAVAILABLE, null);
        return logo.legible() ? new Actual(OK, logo) : new Actual(UNREADABLE, null);
    }

    @TransactionalEventListener
    void alConfirmar(PorBajar e) {
        hilos.execute(() -> {
            try {
                actual(e.companyId());
            } catch (RuntimeException x) {
                LOG.error("No se pudo guardar el logo de la empresa {}", e.companyId(), x);
            }
        });
    }

    private @Nullable CompanyInvoiceLogo bajar(Long companyId, String url) {
        Instant fallo = fallidos.get(url);
        if (fallo != null && fallo.isAfter(Instant.now().minus(ESPERA))) return null;
        Optional<LogoDownloader.Archivo> archivo = descargas.bajar(url);
        if (archivo.isEmpty()) {
            fallidos.put(url, Instant.now());
            return null;
        }
        fallidos.remove(url);
        BufferedImage imagen = leer(archivo.get().bytes());
        CompanyInvoiceLogo nuevo = imagen == null ? CompanyInvoiceLogo.of(companyId, url, null, null, null)
                : CompanyInvoiceLogo.of(companyId, url, png(imagen), imagen.getWidth(), imagen.getHeight());
        try {
            return logos.save(nuevo);
        } catch (RuntimeException e) {
            // Dos a la vez bajaron el mismo: vale el que llegó primero.
            return logos.findByCompanyIdAndSourceUrl(companyId, url).orElseThrow(() -> e);
        }
    }

    /** La imagen al tamaño del papel, o nulo si Java no la lee. */
    static @Nullable BufferedImage leer(byte[] bytes) {
        BufferedImage original;
        try {
            original = ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (original == null) return null;
        double escala = Math.min(1, Math.min((double) MAX_ANCHO / original.getWidth(), (double) MAX_ALTO / original.getHeight()));
        int ancho = Math.max(1, (int) Math.round(original.getWidth() * escala));
        int alto = Math.max(1, (int) Math.round(original.getHeight() * escala));
        BufferedImage lista = new BufferedImage(ancho, alto, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = lista.createGraphics();
        g.drawImage(escala < 1 ? original.getScaledInstance(ancho, alto, Image.SCALE_SMOOTH) : original, 0, 0, null);
        g.dispose();
        return lista;
    }

    private static byte[] png(BufferedImage imagen) {
        try (ByteArrayOutputStream salida = new ByteArrayOutputStream()) {
            ImageIO.write(imagen, "png", salida);
            return salida.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo preparar el logo: " + e.getMessage(), e);
        }
    }
}
