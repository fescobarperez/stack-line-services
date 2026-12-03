package com.erp_maya.salud.controller;

import com.erp_maya.salud.dto.CajaClinicaDtos;
import com.erp_maya.salud.service.SaludAccess;
import com.erp_maya.salud.service.SaludCajaClinicaService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.http.annotation.Status;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

import java.time.LocalDate;
import java.util.List;

/**
 * Caja de la clínica: la cola de citas por cobrar, la cuenta de las citas
 * elegidas y su cobro con una sola factura. Permiso `salud_billing` (lo
 * valida el servicio).
 */
@Controller("/api/salud/caja")
public class SaludCajaClinicaController {

    private final SaludCajaClinicaService service;

    public SaludCajaClinicaController(SaludCajaClinicaService service) {
        this.service = service;
    }

    @Get("/queue")
    public List<CajaClinicaDtos.QueueItem> queue(@Nullable @QueryValue LocalDate from, @Nullable @QueryValue LocalDate to,
                                                 @Nullable @QueryValue Long professionalId, Authentication auth) {
        return service.queue(SaludAccess.of(auth), from, to, professionalId);
    }

    @Post("/preview")
    public CajaClinicaDtos.Account preview(@Valid @Body CajaClinicaDtos.PreviewRequest request, Authentication auth) {
        return service.preview(SaludAccess.of(auth), request);
    }

    @Post("/charge")
    @Status(HttpStatus.CREATED)
    public CajaClinicaDtos.GroupResult charge(@Valid @Body CajaClinicaDtos.GroupChargeRequest request, Authentication auth) {
        return service.charge(SaludAccess.of(auth), request);
    }
}
