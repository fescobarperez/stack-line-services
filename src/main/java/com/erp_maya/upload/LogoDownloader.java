package com.erp_maya.upload;

import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;

/** Baja el logo de una empresa para meterlo en sus documentos. */
@Singleton
public class LogoDownloader {

    private static final Logger log = LoggerFactory.getLogger(LogoDownloader.class);
    /** La pantalla deja subir hasta 2 MB. */
    private static final int MAXIMO = 5 * 1024 * 1024;

    /** @param tipo el que dice el servidor: {@code image/png} */
    public record Archivo(byte[] bytes, String tipo) {}

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(4))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** Vacío si no se pudo bajar. */
    public Optional<Archivo> bajar(String url) {
        try {
            HttpResponse<InputStream> res = http.send(
                    HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(6)).GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream cuerpo = res.body()) {
                if (res.statusCode() / 100 != 2) {
                    log.warn("logo {} respondió {}", url, res.statusCode());
                    return Optional.empty();
                }
                byte[] bytes = cuerpo.readNBytes(MAXIMO + 1);
                if (bytes.length > MAXIMO) {
                    log.warn("logo {} pesa más de {} bytes", url, MAXIMO);
                    return Optional.empty();
                }
                return Optional.of(new Archivo(bytes, res.headers().firstValue("Content-Type").orElse("image/png").split(";")[0].trim()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (IOException | IllegalArgumentException e) {
            log.warn("no se pudo bajar el logo {}: {}", url, e.getMessage());
            return Optional.empty();
        }
    }
}
