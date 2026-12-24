package com.erp_maya.fel.controller;

import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.service.FelSettingsService;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;

/** Qué certificador FEL tiene la empresa. Lo asigna la consola: aquí solo se lee. */
@Controller("/api/company/fel-settings")
public class FelSettingsController {

    private final FelSettingsService service;

    public FelSettingsController(FelSettingsService service) {
        this.service = service;
    }

    @Get
    public FelSettingsDtos.Response get() {
        return service.get();
    }
}
