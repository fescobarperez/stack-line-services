package com.erp_maya.platform.controller;

import com.erp_maya.platform.domain.PlatformOperator;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.CatalogView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.CompanyDesignsView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.DesignIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.DesignView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.EnableIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.PreviewIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.PreviewView;
import com.erp_maya.platform.security.PlatformAccess;
import com.erp_maya.platform.service.PlatformInvoiceDesignService;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;

/** Diseños de factura: el catálogo y los que tiene cada empresa. Leer y ver la muestra: cualquier operador. Cambiar: owner. */
@Controller("/api/platform")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class PlatformInvoiceDesignController {

    private final PlatformInvoiceDesignService service;

    public PlatformInvoiceDesignController(PlatformInvoiceDesignService service) {
        this.service = service;
    }

    @Get("/invoice-designs")
    public CatalogView catalog() {
        return service.catalog();
    }

    @Get("/invoice-designs/{id}")
    public DesignView get(@PathVariable Long id) {
        return service.get(id);
    }

    @Post("/invoice-designs")
    public HttpResponse<DesignView> create(@Body DesignIn in, Authentication auth) {
        return HttpResponse.created(service.create(in, dueno(auth)));
    }

    @Put("/invoice-designs/{id}")
    public DesignView update(@PathVariable Long id, @Body DesignIn in, Authentication auth) {
        return service.update(id, in, dueno(auth));
    }

    @Post("/invoice-designs/{id}/duplicate")
    public HttpResponse<DesignView> duplicate(@PathVariable Long id, Authentication auth) {
        return HttpResponse.created(service.duplicate(id, dueno(auth)));
    }

    @Post("/invoice-designs/{id}/publish")
    public DesignView publish(@PathVariable Long id, Authentication auth) {
        return service.publish(id, dueno(auth));
    }

    @Post("/invoice-designs/{id}/retire")
    public DesignView retire(@PathVariable Long id, Authentication auth) {
        return service.retire(id, dueno(auth));
    }

    @Delete("/invoice-designs/{id}")
    public HttpResponse<?> delete(@PathVariable Long id, Authentication auth) {
        dueno(auth);
        service.delete(id);
        return HttpResponse.noContent();
    }

    /** No guarda nada: dibuja lo que se está editando. */
    @Post("/invoice-designs/preview")
    public PreviewView preview(@Body PreviewIn in) {
        return service.preview(in);
    }

    @Get("/companies/{id}/invoice-designs")
    public CompanyDesignsView companyDesigns(@PathVariable Long id) {
        return service.companyDesigns(id);
    }

    @Put("/companies/{id}/invoice-designs/{designId}")
    public CompanyDesignsView enable(@PathVariable Long id, @PathVariable Long designId, @Body EnableIn in, Authentication auth) {
        return service.enable(id, designId, in, dueno(auth));
    }

    /** Solo el dueño cambia; devuelve su nombre, que queda anotado en lo que hizo. */
    private static String dueno(Authentication auth) {
        PlatformAccess.require(auth, PlatformOperator.OWNER);
        return PlatformAccess.operatorName(auth);
    }
}
