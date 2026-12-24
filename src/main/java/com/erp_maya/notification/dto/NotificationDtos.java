package com.erp_maya.notification.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/** Notificación derivada (alerta calculada en tiempo real). */
public final class NotificationDtos {

    private NotificationDtos() {}

    /**
     * `title` y `body` van en español. `params` trae los mismos datos sueltos
     * (documento, nombre, monto, cantidad…) para que la app arme el texto en el
     * idioma de quien mira.
     *
     * `createdAt` es cuándo pasó y `date` el día al que se refiere (un
     * vencimiento). Los dos faltan en lo que es un estado y no un hecho.
     */
    @Serdeable
    public record Notification(String id, String type, String title, String body, String route,
                               @Nullable Instant createdAt, @Nullable LocalDate date, Map<String, Object> params) {}
}
