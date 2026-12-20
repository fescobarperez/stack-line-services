package com.erp_maya.fel.controller;

import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.service.ConsultaReceptorService;
import com.erp_maya.fel.service.FelSettingsService;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;

/** Certificador FEL de la empresa. La contraseña nunca se devuelve. */
@Controller("/api/company/fel-settings")
public class FelSettingsController {

    private final FelSettingsService service;
    private final ConsultaReceptorService consulta;

    public FelSettingsController(FelSettingsService service, ConsultaReceptorService consulta) {
        this.service = service;
        this.consulta = consulta;
    }

    @Get
    public FelSettingsDtos.Response get() {
        return service.get();
    }

    @Put
    public FelSettingsDtos.Response save(@Body FelSettingsDtos.Request request) {
        return service.save(request);
    }

    /**
     * Autentica contra el certificador con lo guardado. Responde 200 aunque
     * falle: el fallo es el resultado de la prueba, no un error de la petición.
     */
    @Post("/test")
    public FelSettingsDtos.TestResult test() {
        return consulta.probar();
    }
}
