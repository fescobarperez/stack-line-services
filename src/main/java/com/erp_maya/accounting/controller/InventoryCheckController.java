package com.erp_maya.accounting.controller;

import com.erp_maya.accounting.dto.InventoryCheckDtos;
import com.erp_maya.accounting.service.InventoryCheckService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import jakarta.validation.Valid;

/** Contabilidad → Cuadre de inventario: el inventario del libro contra el de la bodega. */
@Controller("/api/accounting/inventory-check")
public class InventoryCheckController {

    private final InventoryCheckService service;

    public InventoryCheckController(InventoryCheckService service) {
        this.service = service;
    }

    /** Los dos inventarios y la partida que los igualaría. No cambia nada. */
    @Get
    public InventoryCheckDtos.Check check(@Nullable @QueryValue Long counterpartId) {
        return service.check(counterpartId);
    }

    @Post
    @Status(HttpStatus.CREATED)
    public InventoryCheckDtos.Last post(@Valid @Body InventoryCheckDtos.Request request) {
        return service.post(request);
    }
}
