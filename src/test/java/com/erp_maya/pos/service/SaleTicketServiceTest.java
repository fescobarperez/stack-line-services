package com.erp_maya.pos.service;

import com.erp_maya.pos.dto.SaleDtos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SaleTicketServiceTest {

    private static String archivo(String docNumber) { return archivo(docNumber, null); }

    private static String archivo(String docNumber, SaleDtos.TicketFel fel) {
        return SaleTicketService.archivo(new SaleDtos.Ticket(7L, "FACT", docNumber, null, null, null, null, null, null, null, null,
                null, null, null, List.of(), null, null, null, null, null, null, null, false, fel, null, null, null, null, null, null,
                null, null));
    }

    private static SaleDtos.TicketFel fel(String modo) {
        return new SaleDtos.TicketFel("FACT", "17629DA1", "798639410", null, null, null, "autorizado", modo, null, null, null, null);
    }

    @Test
    void nombreDeArchivoLimpio() {
        assertEquals("Ticket-FAC-000123.pdf", archivo("FAC-000123"));
        assertEquals("Ticket-A_1_2.pdf", archivo("A/1 2"));
        assertEquals("Ticket-venta-7.pdf", archivo(null));
        assertEquals("Ticket-17629DA1-798639410.pdf", archivo("FAC-000123", fel("produccion")));
        assertEquals("Ticket-FAC-000123.pdf", archivo("FAC-000123", fel("simulado")));
    }
}
