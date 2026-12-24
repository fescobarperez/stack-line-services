package com.erp_maya.accounting.controller;

import com.erp_maya.accounting.dto.AccountDtos;
import com.erp_maya.accounting.service.AccountService;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import jakarta.validation.Valid;

import java.util.List;

@Controller("/api/accounts")
public class AccountController {

    private final AccountService service;

    public AccountController(AccountService service) {
        this.service = service;
    }

    @Get
    public List<AccountDtos.Response> list() {
        return service.list();
    }

    @Get("/{id}")
    public AccountDtos.Response get(Long id) {
        return service.get(id);
    }

    /** Dónde se usa la cuenta: dice si se puede eliminar o suspender, y por qué no. */
    @Get("/{id}/usage")
    public AccountDtos.Usage usage(Long id) {
        return service.usage(id);
    }

    @Post
    @Status(HttpStatus.CREATED)
    public AccountDtos.Response create(@Valid @Body AccountDtos.Request request) {
        return service.create(request);
    }

    @Put("/{id}")
    public AccountDtos.Response update(Long id, @Valid @Body AccountDtos.Request request) {
        return service.update(id, request);
    }

    @Put("/{id}/suspend")
    public AccountDtos.Response suspend(Long id) {
        return service.suspend(id);
    }

    @Put("/{id}/enable")
    public AccountDtos.Response enable(Long id) {
        return service.enable(id);
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void delete(Long id) {
        service.delete(id);
    }
}
