package com.erp_maya.agent.attachment;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Status;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

/**
 * Archivos del chat del asistente (imágenes o PDF). El front sube el archivo y
 * manda su id en el turno; el asistente lo baja aquí con el token del usuario
 * para leerlo.
 * Viven bajo /api/agent, así que solo existen con el módulo de IA activo.
 */
@Controller("/api/agent/attachments")
public class AgentAttachmentController {

    private final AgentAttachmentService service;

    public AgentAttachmentController(AgentAttachmentService service) {
        this.service = service;
    }

    @Post
    @Status(HttpStatus.CREATED)
    public AgentAttachmentDtos.Saved upload(@Valid @Body AgentAttachmentDtos.Upload request,
                                            @Nullable Authentication auth) {
        return service.save(request, userId(auth));
    }

    @Get("/{id}")
    public HttpResponse<?> content(Long id, @Nullable Authentication auth) {
        return service.get(id, userId(auth))
                .<HttpResponse<?>>map(a -> HttpResponse.ok(a.getContent())
                        .contentType(a.getMimeType())
                        .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600"))
                .orElseGet(HttpResponse::notFound);
    }

    private static Long userId(@Nullable Authentication auth) {
        if (auth == null) return null;
        Object v = auth.getAttributes().get("userId");
        if (v instanceof Number n) return n.longValue();
        try {
            return v == null ? null : Long.valueOf(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
