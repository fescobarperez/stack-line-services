package com.erp_maya.export.controller;

import com.erp_maya.export.dto.ExportDtos;
import com.erp_maya.export.service.TablePdfService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Produces;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.authentication.Authentication;

/**
 * Exportar a PDF. No consulta datos de ningún módulo: maqueta los que manda la
 * pantalla, que ya pasaron por los permisos de cada una.
 */
@Controller("/api/exports")
@ExecuteOn(TaskExecutors.BLOCKING)
public class ExportController {

    private final TablePdfService pdfs;

    public ExportController(TablePdfService pdfs) {
        this.pdfs = pdfs;
    }

    @Post("/pdf")
    @Produces("application/pdf")
    public HttpResponse<byte[]> pdf(@Body ExportDtos.PdfRequest body, @Nullable Authentication quien) {
        Object nombre = quien == null ? null : quien.getAttributes().get("name");
        return HttpResponse.ok(pdfs.generar(body, nombre == null ? "" : nombre.toString()))
                .header("Content-Disposition", "attachment; filename=\"exportacion.pdf\"");
    }
}
