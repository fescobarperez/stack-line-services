package com.erp_maya.salud.controller;

import com.erp_maya.salud.dto.SuppliesDtos;
import com.erp_maya.salud.service.SaludAccess;
import com.erp_maya.salud.service.SaludSuppliesService;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Delete;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Put;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

import java.util.List;

/**
 * Insumos usados en una cita: la lista, su cierre y su reapertura, y el kit
 * de insumos de cada tipo de cita. Cada operación sobre la lista la devuelve
 * completa, así la pantalla no arma nada a mano.
 * Los permisos (`salud_supplies`, `salud_billing|ver` para leer la lista y
 * `agenda_config` para el kit) los valida el servicio.
 */
@Controller("/api/salud")
public class SaludSuppliesController {

    private final SaludSuppliesService service;

    public SaludSuppliesController(SaludSuppliesService service) {
        this.service = service;
    }

    @Get("/appointments/{id}/supplies")
    public SuppliesDtos.SuppliesView list(Long id, Authentication auth) {
        return service.list(SaludAccess.of(auth), id);
    }

    @Post("/appointments/{id}/supplies")
    public SuppliesDtos.SuppliesView add(Long id, @Valid @Body SuppliesDtos.SupplyRequest request, Authentication auth) {
        return service.add(SaludAccess.of(auth), id, request);
    }

    @Put("/supplies/{id}")
    public SuppliesDtos.SuppliesView update(Long id, @Valid @Body SuppliesDtos.SupplyRequest request, Authentication auth) {
        return service.update(SaludAccess.of(auth), id, request);
    }

    @Delete("/supplies/{id}")
    public SuppliesDtos.SuppliesView remove(Long id, Authentication auth) {
        return service.remove(SaludAccess.of(auth), id);
    }

    @Post("/appointments/{id}/supplies/close")
    public SuppliesDtos.SuppliesView close(Long id, @Valid @Body SuppliesDtos.CloseRequest request, Authentication auth) {
        return service.close(SaludAccess.of(auth), id, request);
    }

    @Post("/appointments/{id}/supplies/reopen")
    public SuppliesDtos.SuppliesView reopen(Long id, @Valid @Body SuppliesDtos.ReopenRequest request, Authentication auth) {
        return service.reopen(SaludAccess.of(auth), id, request);
    }

    /** Cómo quedaría la lista con estos insumos, sin guardar nada (lote, existencia, precio y costo). */
    @Post("/appointments/{id}/supplies/preview")
    public SuppliesDtos.BatchPreview previewBatch(Long id, @Valid @Body SuppliesDtos.BatchRequest request, Authentication auth) {
        return service.previewBatch(SaludAccess.of(auth), id, request);
    }

    /** Agrega varios insumos de una vez (todos o ninguno). */
    @Post("/appointments/{id}/supplies/batch")
    public SuppliesDtos.SuppliesView addBatch(Long id, @Valid @Body SuppliesDtos.BatchRequest request, Authentication auth) {
        return service.addBatch(SaludAccess.of(auth), id, request);
    }

    /** Agrega a la lista lo del kit del tipo de cita que todavía no está. */
    @Post("/appointments/{id}/supplies/kit")
    public SuppliesDtos.SuppliesView applyKit(Long id, Authentication auth) {
        return service.applyKit(SaludAccess.of(auth), id);
    }

    /** A qué pacientes se les aplicó un lote (pide `clinical_record|ver`). */
    @Get("/lots/{id}/patients")
    public List<SuppliesDtos.LotPatient> lotPatients(Long id, Authentication auth) {
        return service.lotPatients(SaludAccess.of(auth), id);
    }

    @Get("/appointment-types/{id}/kit")
    public List<SuppliesDtos.KitItemView> kit(Long id, Authentication auth) {
        return service.kit(SaludAccess.of(auth), id);
    }

    @Put("/appointment-types/{id}/kit")
    public List<SuppliesDtos.KitItemView> saveKit(Long id, @Valid @Body SuppliesDtos.KitRequest request, Authentication auth) {
        return service.saveKit(SaludAccess.of(auth), id, request);
    }
}
