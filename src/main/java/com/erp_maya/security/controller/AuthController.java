package com.erp_maya.security.controller;

import com.erp_maya.security.dto.AuthDtos;
import com.erp_maya.security.service.AuthService;
import com.erp_maya.security.service.CompanyLookupService;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.server.util.HttpClientAddressResolver;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import jakarta.validation.Valid;

/** Autenticación: lo público de la pantalla de ingreso. El login devuelve el JWT de sesión. */
@Controller("/api/auth")
@Secured(SecurityRule.IS_ANONYMOUS)
public class AuthController {

    private final AuthService service;
    private final CompanyLookupService companies;
    /** Detrás de Caddy la IP de quien visita llega en X-Forwarded-For. */
    private final HttpClientAddressResolver addresses;

    public AuthController(AuthService service, CompanyLookupService companies, HttpClientAddressResolver addresses) {
        this.service = service;
        this.companies = companies;
        this.addresses = addresses;
    }

    @Post("/login")
    public AuthDtos.LoginResponse login(@Valid @Body AuthDtos.LoginRequest request) {
        return service.login(request);
    }

    /** ¿Existe esta empresa y en qué ambiente estoy entrando? 404 si el código no existe. */
    @Get("/company")
    @ExecuteOn(TaskExecutors.BLOCKING)
    public AuthDtos.CompanyPreview company(@QueryValue String code, HttpRequest<?> request) {
        return companies.find(code, addresses.resolve(request));
    }
}
