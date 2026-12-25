package com.erp_maya.security.controller;

import com.erp_maya.security.dto.AuthDtos;
import com.erp_maya.security.service.PasswordResetService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.server.util.HttpClientAddressResolver;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import jakarta.validation.Valid;

/** «¿Olvidaste tu contraseña?» del login. El enlace que llega lo atiende {@link ActivationController}. */
@Controller("/api/auth/password-reset")
@Secured(SecurityRule.IS_ANONYMOUS)
@ExecuteOn(TaskExecutors.BLOCKING)
public class PasswordResetController {

    private final PasswordResetService service;
    /** Detrás de Caddy la IP de quien visita llega en X-Forwarded-For. */
    private final HttpClientAddressResolver addresses;

    public PasswordResetController(PasswordResetService service, HttpClientAddressResolver addresses) {
        this.service = service;
        this.addresses = addresses;
    }

    /** No dice si el correo tiene cuenta: solo si a esa empresa le funciona el camino del correo. */
    @Post
    public AuthDtos.PasswordResetResponse request(@Valid @Body AuthDtos.PasswordResetRequest body, HttpRequest<?> request) {
        return service.request(body, addresses.resolve(request));
    }
}
