package com.erp_maya.platform.controller;

import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.service.ConsultaReceptorService;
import com.erp_maya.platform.domain.PlatformOperator;
import com.erp_maya.platform.dto.PlatformFelDtos.CatalogView;
import com.erp_maya.platform.dto.PlatformFelDtos.CertifierIn;
import com.erp_maya.platform.dto.PlatformFelDtos.CertifierView;
import com.erp_maya.platform.dto.PlatformFelDtos.CompanyFelIn;
import com.erp_maya.platform.dto.PlatformFelDtos.CompanyFelView;
import com.erp_maya.platform.security.PlatformAccess;
import com.erp_maya.platform.service.PlatformFelService;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Patch;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;

import java.util.List;

/**
 * Certificadores FEL: el registro y el que usa cada empresa, con sus
 * credenciales. Leer: cualquier operador. Probar: owner y support. Cambiar: owner.
 */
@Controller("/api/platform")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class PlatformFelController {

    private final PlatformFelService service;
    private final ConsultaReceptorService consulta;

    public PlatformFelController(PlatformFelService service, ConsultaReceptorService consulta) {
        this.service = service;
        this.consulta = consulta;
    }

    @Get("/fel/certifiers")
    public CatalogView catalog() {
        return service.catalog();
    }

    @Post("/fel/certifiers")
    public HttpResponse<CertifierView> create(@Body CertifierIn in, Authentication auth) {
        PlatformAccess.require(auth, PlatformOperator.OWNER);
        return HttpResponse.created(service.create(in, operador(auth)));
    }

    @Patch("/fel/certifiers/{id}")
    public CertifierView update(@PathVariable Long id, @Body CertifierIn in, Authentication auth) {
        PlatformAccess.require(auth, PlatformOperator.OWNER);
        return service.update(id, in, operador(auth));
    }

    @Get("/fel/companies")
    public List<CompanyFelView> companies() {
        return service.companies();
    }

    @Get("/companies/{id}/fel")
    public CompanyFelView get(@PathVariable Long id) {
        return service.get(id);
    }

    @Put("/companies/{id}/fel")
    public CompanyFelView save(@PathVariable Long id, @Body CompanyFelIn in, Authentication auth) {
        PlatformAccess.require(auth, PlatformOperator.OWNER);
        return service.save(id, in, operador(auth));
    }

    /**
     * Autentica contra el certificador con lo guardado. Responde 200 aunque
     * falle: el fallo es el resultado de la prueba, no un error de la petición.
     */
    @Post("/companies/{id}/fel/test")
    public FelSettingsDtos.TestResult test(@PathVariable Long id, Authentication auth) {
        PlatformAccess.require(auth, PlatformOperator.OWNER, PlatformOperator.SUPPORT);
        return consulta.probar(service.get(id).companyId());
    }

    private static String operador(Authentication auth) {
        Object name = auth.getAttributes().get("name");
        return name == null ? "Operador" : name.toString();
    }
}
