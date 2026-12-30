package com.erp_maya.catalog.controller;

import com.erp_maya.catalog.dto.ProductLoadDtos;
import com.erp_maya.catalog.service.ProductLoadService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

import java.util.List;

/** Inventario → Cargar catálogo. */
@Controller("/api/product-loads")
public class ProductLoadController {

    private final ProductLoadService service;

    public ProductLoadController(ProductLoadService service) {
        this.service = service;
    }

    @Get
    public List<ProductLoadDtos.Load> list() {
        return service.list();
    }

    @Get("/{id}")
    public ProductLoadDtos.Load get(Long id) {
        return service.get(id);
    }

    /** `kind`: create, update, same, error o note (las que traen aviso); vacío = todas. */
    @Get("/{id}/rows")
    public Page<ProductLoadDtos.Row> rows(Long id, @Nullable @QueryValue String kind,
                                          @QueryValue(defaultValue = "0") int page, @QueryValue(defaultValue = "25") int size) {
        return service.rows(id, kind, page, size);
    }

    /** Revisa el archivo y dice qué se haría con cada fila. No guarda ningún producto. */
    @Post
    @Status(HttpStatus.CREATED)
    public ProductLoadDtos.Load review(@Valid @Body ProductLoadDtos.Request request, @Nullable Authentication authentication) {
        return service.review(request, userId(authentication));
    }

    /** Guarda el siguiente bloque. Se llama hasta que `status` es done; si se cortó, sigue donde quedó. */
    @Post("/{id}/save")
    public ProductLoadDtos.Load save(Long id, @Nullable Authentication authentication) {
        return service.save(id, userId(authentication));
    }

    /** Descarta una que no se ha guardado. */
    @Delete("/{id}")
    @Status(HttpStatus.NO_CONTENT)
    public void discard(Long id) {
        service.discard(id);
    }

    private static @Nullable Long userId(@Nullable Authentication authentication) {
        Object uid = authentication == null ? null : authentication.getAttributes().get("userId");
        return uid instanceof Number n ? n.longValue() : uid != null ? Long.valueOf(uid.toString()) : null;
    }
}
