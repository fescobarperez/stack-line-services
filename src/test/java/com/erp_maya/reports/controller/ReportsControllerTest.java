package com.erp_maya.reports.controller;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Los días que se le pueden pedir a Reportería. */
class ReportsControllerTest {

    @Test
    void cabeElAnioEnCursoCompletoAunqueSeaBisiesto() {
        assertEquals(1, ReportsController.ventana(1));
        assertEquals(359, ReportsController.ventana(359));
        assertEquals(366, ReportsController.ventana(366));
    }

    @Test
    void sinDiasOConUnaCantidadSinSentidoSonTreinta() {
        assertEquals(30, ReportsController.ventana(null));
        assertEquals(30, ReportsController.ventana(0));
        assertEquals(30, ReportsController.ventana(367));
    }
}
