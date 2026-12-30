package com.erp_maya.pos.controller;

import com.erp_maya.pos.dto.PosOptionsDtos;
import com.erp_maya.pos.service.PosCreditService;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;

/** Lo que la caja necesita saber para cobrar: sin pedirle al cajero permiso de Configuración ni de Clientes. */
@Controller("/api/pos")
public class PosOptionsController {

    private final PosCreditService service;

    public PosOptionsController(PosCreditService service) {
        this.service = service;
    }

    @Get("/options")
    public PosOptionsDtos.Options options() {
        return service.options();
    }

    /** El límite, el saldo y el vencimiento de un cliente. */
    @Get("/credit")
    public PosOptionsDtos.Credit credit(@QueryValue Long clientId) {
        return service.credit(clientId);
    }
}
