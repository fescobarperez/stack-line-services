package com.erp_maya.invoice;

import io.micronaut.core.annotation.Nullable;

/** Quién emite, tal como va impreso. Se guarda con la factura: mudarse o cambiar de nombre no cambia las ya emitidas. */
public record InvoiceIssuer(String tradeName, String legalName, @Nullable String nit, @Nullable String address,
                            @Nullable String phone, @Nullable String branchName) {}
