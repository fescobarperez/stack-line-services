package com.erp_maya.payable.service;

import com.erp_maya.payable.domain.PurchaseInvoice;
import com.erp_maya.payable.dto.PayableDtos;
import com.erp_maya.purchasing.domain.PurchaseOrder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** La factura de proveedor lleva el número de su orden: el id no le dice nada a quien la busca. */
class InvoiceOrderNumberTest {

    @Test
    void llevaElNumeroDeSuOrden() {
        PurchaseOrder orden = new PurchaseOrder();
        orden.setDocNumber("OC-2026-014");
        PurchaseInvoice factura = new PurchaseInvoice();
        factura.setPurchaseOrder(orden);

        assertEquals("OC-2026-014", PayableService.toInvoice(factura).purchaseOrderNumber());
    }

    @Test
    void sinOrdenNoLlevaNumero() {
        PayableDtos.InvoiceResponse r = PayableService.toInvoice(new PurchaseInvoice());

        assertNull(r.purchaseOrderId());
        assertNull(r.purchaseOrderNumber());
    }
}
