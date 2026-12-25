package com.erp_maya.payable.controller;

import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.payable.dto.PayableDtos;
import com.erp_maya.payable.service.PayableService;
import com.erp_maya.receivable.dto.PaymentDtos;
import com.erp_maya.receivable.service.PaymentService;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Post;
import io.micronaut.http.annotation.Status;
import jakarta.validation.Valid;

@Controller("/api/supplier-payments")
public class SupplierPaymentController {

    private final PayableService service;
    private final PaymentService payments;

    public SupplierPaymentController(PayableService service, PaymentService payments) {
        this.service = service;
        this.payments = payments;
    }

    @Get
    public Page<PayableDtos.PaymentResponse> list(Pageable pageable) {
        return service.listPayments(pageable);
    }

    /** De qué cuentas puede salir un pago: de banco y de caja. */
    @Get("/accounts")
    public PaymentDtos.Destinations accounts() {
        return payments.destinations(PostingCase.CXP_PAGO);
    }

    @Post
    @Status(HttpStatus.CREATED)
    public PayableDtos.PaymentResponse create(@Valid @Body PayableDtos.PaymentRequest request) {
        return service.createPayment(request);
    }
}
