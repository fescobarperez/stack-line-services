package com.erp_maya.payable.controller;

import com.erp_maya.agent.attachment.AgentAttachmentService;
import com.erp_maya.payable.dto.PayableDtos;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos;
import com.erp_maya.payable.service.PayableService;
import com.erp_maya.payable.service.PurchaseRegistrationService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpHeaders;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Status;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

@Controller("/api/purchase-invoices")
public class PurchaseInvoiceController {

    private final PayableService service;
    private final PurchaseRegistrationService registration;
    private final AgentAttachmentService attachments;

    public PurchaseInvoiceController(PayableService service, PurchaseRegistrationService registration,
                                     AgentAttachmentService attachments) {
        this.service = service;
        this.registration = registration;
        this.attachments = attachments;
    }

    @Get
    public Page<PayableDtos.InvoiceResponse> list(Pageable pageable) {
        return service.listInvoices(pageable);
    }

    /** Lo que necesita la captura de una factura: órdenes por facturar, cuentas de gasto e IVA. */
    @Get("/form")
    public PayableDtos.InvoiceForm form() {
        return service.invoiceForm();
    }

    @Post
    @Status(HttpStatus.CREATED)
    public PayableDtos.InvoiceResponse create(@Valid @Body PayableDtos.InvoiceRequest request) {
        return service.createInvoice(request);
    }

    /**
     * Vista previa del registro de una factura con sus renglones e impuestos
     * (la que arma el asistente desde la foto). No guarda nada.
     */
    @Post("/register/preview")
    public PurchaseRegistrationDtos.Preview registerPreview(@Valid @Body PurchaseRegistrationDtos.Request request,
                                                            @Nullable Authentication auth) {
        return registration.preview(request, userId(auth));
    }

    /**
     * Registra la factura: proveedor y productos nuevos, ingreso a bodega y
     * cuenta por pagar, en una sola transacción. 409 si la vista previa tiene
     * errores (los dice) o si la factura ya estaba registrada.
     */
    @Post("/register")
    @Status(HttpStatus.CREATED)
    public PurchaseRegistrationDtos.Registered register(@Valid @Body PurchaseRegistrationDtos.Request request,
                                                        @Nullable Authentication auth) {
        return registration.register(request, userId(auth));
    }

    /** La imagen de la factura, si se registró con una. */
    @Get("/{id}/attachment")
    public HttpResponse<?> attachment(Long id) {
        return attachments.forPurchaseInvoice(id)
                .<HttpResponse<?>>map(a -> HttpResponse.ok(a.getContent())
                        .contentType(a.getMimeType())
                        .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600"))
                .orElseGet(HttpResponse::notFound);
    }

    private static Long userId(@Nullable Authentication auth) {
        if (auth == null) return null;
        Object v = auth.getAttributes().get("userId");
        if (v instanceof Number n) return n.longValue();
        try {
            return v == null ? null : Long.valueOf(v.toString());
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
