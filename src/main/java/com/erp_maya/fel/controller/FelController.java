package com.erp_maya.fel.controller;

import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.service.ConsultaReceptorService;
import com.erp_maya.fel.service.FelService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MediaType;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import jakarta.validation.Valid;

import java.nio.charset.StandardCharsets;

/** Varias rutas esperan al certificador: nunca en el hilo que atiende las demás peticiones. */
@Controller("/api/fel")
@ExecuteOn(TaskExecutors.BLOCKING)
public class FelController {

    private final FelService service;
    private final ConsultaReceptorService consulta;

    public FelController(FelService service, ConsultaReceptorService consulta) {
        this.service = service;
        this.consulta = consulta;
    }

    @Get("/documents")
    public Page<FelDtos.Response> list(Pageable pageable) {
        return service.list(pageable);
    }

    @Get("/documents/{id}")
    public FelDtos.Response get(Long id) {
        return service.get(id);
    }

    @Post("/certify")
    @Status(HttpStatus.CREATED)
    public FelDtos.Response certify(@Valid @Body FelDtos.CertifyRequest request) {
        // Fuera de su transacción: espera la respuesta del certificador, con el DTE ya guardado.
        return service.esperar(service.certify(request));
    }

    /** Envía ya un DTE por certificar, corregido si lo rechazaron. */
    @Post("/documents/{id}/retry")
    public FelDtos.Response retry(Long id, @Nullable @Valid @Body FelDtos.RetryRequest request) {
        return service.reenviar(id, request);
    }

    /** La factura en PDF, como la da el certificador. */
    @Get(value = "/documents/{id}/pdf", produces = MediaType.APPLICATION_PDF)
    public HttpResponse<byte[]> pdf(Long id) {
        return descarga(service.pdf(id), "DTE-" + id + ".pdf");
    }

    /** El XML firmado: el documento legal. */
    @Get(value = "/documents/{id}/xml", produces = MediaType.APPLICATION_XML)
    public HttpResponse<byte[]> xml(Long id) {
        return descarga(service.xml(id).getBytes(StandardCharsets.UTF_8), "DTE-" + id + ".xml");
    }

    /** El XML firmado con que se anuló. */
    @Get(value = "/documents/{id}/annulment-xml", produces = MediaType.APPLICATION_XML)
    public HttpResponse<byte[]> annulmentXml(Long id) {
        return descarga(service.xmlDeAnulacion(id).getBytes(StandardCharsets.UTF_8), "DTE-" + id + "-anulacion.xml");
    }

    private static HttpResponse<byte[]> descarga(byte[] archivo, String nombre) {
        return HttpResponse.ok(archivo).header("Content-Disposition", "attachment; filename=\"" + nombre + "\"");
    }

    /**
     * Nombre fiscal de un NIT según la SAT, por medio del certificador. Siempre
     * 200: el resultado (encontrado, inválido, sin certificador…) va en `estado`.
     */
    @Get("/receptor{?nit}")
    public FelSettingsDtos.Receptor receptor(@Nullable String nit) {
        return consulta.consultar(nit);
    }
}
