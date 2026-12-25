package com.erp_maya.loyalty.controller;

import com.erp_maya.loyalty.dto.LoyaltyDtos;
import com.erp_maya.loyalty.service.LoyaltyProgramService;
import com.erp_maya.loyalty.service.LoyaltyService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import jakarta.validation.Valid;

import java.util.List;

@Controller("/api/loyalty")
public class LoyaltyController {

    private final LoyaltyService service;
    private final LoyaltyProgramService program;

    public LoyaltyController(LoyaltyService service, LoyaltyProgramService program) {
        this.service = service;
        this.program = program;
    }

    /** Las reglas de puntos de la empresa. */
    @Get("/program")
    public LoyaltyDtos.Program program() {
        return program.get();
    }

    @Put("/program")
    public LoyaltyDtos.Program saveProgram(@Valid @Body LoyaltyDtos.Program request) {
        return program.save(request);
    }

    @Get("/accounts")
    public List<LoyaltyDtos.AccountResponse> list(@Nullable @QueryValue Long clientId) {
        return service.list(clientId);
    }

    /** Movimientos de todas las cuentas, los más recientes primero. */
    @Get("/movements")
    public Page<LoyaltyDtos.MovementResponse> recent(Pageable pageable) {
        return service.recent(pageable);
    }

    @Get("/accounts/{id}")
    public LoyaltyDtos.AccountResponse get(Long id) {
        return service.get(id);
    }

    @Post("/accounts")
    @Status(HttpStatus.CREATED)
    public LoyaltyDtos.AccountResponse create(@Valid @Body LoyaltyDtos.AccountRequest request) {
        return service.create(request);
    }

    @Get("/accounts/{id}/movements")
    public List<LoyaltyDtos.MovementResponse> movements(Long id) {
        return service.movements(id);
    }

    @Post("/accounts/{id}/movements")
    @Status(HttpStatus.CREATED)
    public LoyaltyDtos.MovementResponse addMovement(Long id, @Valid @Body LoyaltyDtos.MovementRequest request) {
        return service.addMovement(id, request);
    }
}
