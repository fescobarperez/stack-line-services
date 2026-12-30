package com.erp_maya.returns.controller;

import com.erp_maya.fel.service.FelService;
import com.erp_maya.returns.dto.CreditNoteDtos;
import com.erp_maya.returns.service.CreditNoteService;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

import java.util.List;

@Controller("/api/credit-notes")
public class CreditNoteController {

    private final CreditNoteService service;
    private final FelService fel;

    public CreditNoteController(CreditNoteService service, FelService fel) {
        this.service = service;
        this.fel = fel;
    }

    @Get
    public Page<CreditNoteDtos.Response> list(Pageable pageable) {
        return service.list(pageable);
    }

    @Get("/{id}")
    public CreditNoteDtos.Response get(Long id) {
        return service.get(id);
    }

    /** Ventas a las que se les puede hacer una nota: por número, cliente o NIT. */
    @Get("/sales{?q}")
    public List<CreditNoteDtos.SaleOption> sales(@Nullable @QueryValue String q) {
        return service.options(q);
    }

    /** Lo que queda por devolver de una venta, renglón por renglón. */
    @Get("/sales/{saleId}")
    public CreditNoteDtos.Returnable returnable(Long saleId, @Nullable Authentication authentication) {
        return service.returnable(saleId, userId(authentication));
    }

    @Post
    @Status(HttpStatus.CREATED)
    public CreditNoteDtos.Response create(@Valid @Body CreditNoteDtos.Request request,
                                          @Nullable Authentication authentication) {
        return service.create(request, userId(authentication));
    }

    @Put("/{id}/fel")
    @ExecuteOn(TaskExecutors.BLOCKING)
    public CreditNoteDtos.Response retryFel(Long id, @Nullable @Body CreditNoteDtos.FelRequest request) {
        Long documento = service.documentOf(id);
        // Fuera de la transacción de la nota: espera al certificador, que guarda en ella cómo quedó.
        if (documento != null && fel.reenviarDeVenta(documento)) return service.get(id);
        return service.retryFel(id, request);
    }

    private static Long userId(@Nullable Authentication authentication) {
        Object uid = authentication == null ? null : authentication.getAttributes().get("userId");
        return uid instanceof Number n ? n.longValue() : null;
    }
}
