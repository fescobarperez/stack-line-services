package com.erp_maya.pos.controller;

import com.erp_maya.pos.dto.PosProductDtos;
import com.erp_maya.pos.service.PosProductService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.QueryValue;

import java.util.List;

/** El buscador de la caja. */
@Controller("/api/pos/products")
public class PosProductController {

    private final PosProductService service;

    public PosProductController(PosProductService service) {
        this.service = service;
    }

    @Get
    public Page<PosProductDtos.Product> list(@Nullable @QueryValue String q,
                                             @Nullable @QueryValue Long categoryId,
                                             @Nullable @QueryValue Long branchId,
                                             @Nullable @QueryValue Long clientId,
                                             @Nullable @QueryValue List<Long> ids,
                                             @QueryValue(defaultValue = "0") int page,
                                             @QueryValue(defaultValue = "40") int size) {
        return service.list(q, categoryId, branchId, clientId, ids, page, size);
    }
}
