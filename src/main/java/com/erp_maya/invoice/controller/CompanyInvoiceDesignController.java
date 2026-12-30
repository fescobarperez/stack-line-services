package com.erp_maya.invoice.controller;

import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.Preview;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.SaveRequest;
import com.erp_maya.invoice.dto.CompanyInvoiceDesignDtos.View;
import com.erp_maya.invoice.service.CompanyInvoiceDesignService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

/** Configuración → Diseño de factura. El catálogo lo administra la consola de la plataforma. */
@Controller("/api/company/invoice-designs")
@ExecuteOn(TaskExecutors.BLOCKING)   // La vista previa puede bajar el logo.
public class CompanyInvoiceDesignController {

    private final CompanyInvoiceDesignService service;

    public CompanyInvoiceDesignController(CompanyInvoiceDesignService service) {
        this.service = service;
    }

    @Get
    public View get() {
        return service.get();
    }

    @Put
    public View save(@Valid @Body SaveRequest request, @Nullable Authentication authentication) {
        return service.save(request.areas(), authentication == null ? null : authentication.getName());
    }

    /** @param designId sin él, el estándar */
    @Get("/preview")
    public Preview preview(@Nullable @QueryValue Long designId, @Nullable @QueryValue String footer) {
        return service.preview(designId, footer);
    }
}
