package com.erp_maya.pricing.controller;

import com.erp_maya.pricing.dto.PriceListDtos;
import com.erp_maya.pricing.service.PriceListService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import jakarta.validation.Valid;

import java.util.List;

/** Listas de precios: «Mayorista», «Contratista». */
@Controller("/api/price-lists")
public class PriceListController {

    private final PriceListService service;

    public PriceListController(PriceListService service) {
        this.service = service;
    }

    @Get
    public List<PriceListDtos.Response> list() {
        return service.list();
    }

    @Post
    @Status(HttpStatus.CREATED)
    public PriceListDtos.Response create(@Valid @Body PriceListDtos.Request request) {
        return service.create(request);
    }

    @Put("/{id}")
    public PriceListDtos.Response update(Long id, @Valid @Body PriceListDtos.Request request) {
        return service.update(id, request);
    }

    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void delete(Long id) {
        service.delete(id);
    }

    /** Los productos con precio propio en la lista. */
    @Get("/{id}/prices")
    public Page<PriceListDtos.OwnPrice> prices(Long id, @Nullable @QueryValue String q,
                                               @QueryValue(defaultValue = "0") int page,
                                               @QueryValue(defaultValue = "20") int size) {
        return service.ownPrices(id, q, page, size);
    }

    @Put("/{id}/prices")
    public PriceListDtos.OwnPrice setPrice(Long id, @Valid @Body PriceListDtos.OwnPriceRequest request) {
        return service.setOwnPrice(id, request);
    }

    @Delete("/{id}/prices/{priceId}")
    @Status(HttpStatus.NO_CONTENT)
    public void deletePrice(Long id, Long priceId) {
        service.deleteOwnPrice(id, priceId);
    }
}
