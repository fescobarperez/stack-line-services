package com.erp_maya.accounting.controller;

import com.erp_maya.accounting.dto.AccountingPeriodDtos;
import com.erp_maya.accounting.service.AccountingPeriodService;
import com.erp_maya.accounting.service.PeriodClosingService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

import java.util.List;

@Controller("/api/accounting-periods")
public class AccountingPeriodController {

    private final AccountingPeriodService service;
    private final PeriodClosingService closing;

    public AccountingPeriodController(AccountingPeriodService service, PeriodClosingService closing) {
        this.service = service;
        this.closing = closing;
    }

    @Get
    public List<AccountingPeriodDtos.Response> list() {
        return service.list();
    }

    @Get("/{id}")
    public AccountingPeriodDtos.Response get(Long id) {
        return service.get(id);
    }

    @Post
    @Status(HttpStatus.CREATED)
    public AccountingPeriodDtos.Response create(@Valid @Body AccountingPeriodDtos.Request request) {
        return service.create(request);
    }

    /** Qué falta y qué pasaría al cerrar el período. No cambia nada. */
    @Get("/{id}/closing")
    public AccountingPeriodDtos.Closing closing(Long id) {
        return closing.preview(id);
    }

    @Put("/{id}/close")
    public AccountingPeriodDtos.Response close(Long id, @Nullable @Body AccountingPeriodDtos.CloseRequest request,
                                               @Nullable Authentication authentication) {
        return closing.close(id, request != null && Boolean.TRUE.equals(request.acceptWarnings()), userId(authentication));
    }

    @Put("/{id}/reopen")
    public AccountingPeriodDtos.Response reopen(Long id, @Nullable @Body AccountingPeriodDtos.ReopenRequest request,
                                                @Nullable Authentication authentication) {
        return closing.reopen(id, request == null ? null : request.reason(), userId(authentication));
    }

    /** La cuenta de capital a la que el cierre del ejercicio lleva el resultado. */
    @Put("/result-account")
    @Status(HttpStatus.NO_CONTENT)
    public void resultAccount(@Valid @Body AccountingPeriodDtos.ResultAccountRequest request) {
        closing.setResultAccount(request.accountId());
    }

    private static Long userId(@Nullable Authentication authentication) {
        Object uid = authentication == null ? null : authentication.getAttributes().get("userId");
        return uid instanceof Number n ? n.longValue() : null;
    }
}
