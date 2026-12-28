package com.erp_maya.tour.service;

import com.erp_maya.tour.dto.UserTourDtos;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Recorridos guiados: cuándo salen solos y qué se anota de quien los ve. */
class UserTourServiceTest {

    @Test
    void salenSolosSalvoQueLaEmpresaLosApague() {
        assertTrue(UserTourService.activos(null));
        assertTrue(UserTourService.activos(""));       // Configuración guarda en blanco lo que nadie tocó
        assertTrue(UserTourService.activos("true"));
        assertFalse(UserTourService.activos("false"));
        assertFalse(UserTourService.activos(" FALSE "));
    }

    @Test
    void elCodigoEsElNombreDeUnaPantalla() {
        assertEquals("pos", UserTourService.codigo("pos"));
        assertEquals("salud_billing", UserTourService.codigo("salud_billing"));
        for (String malo : new String[]{null, "", "POS", "pos;drop", "../pos", "a".repeat(41)}) {
            assertThrows(IllegalStateException.class, () -> UserTourService.codigo(malo), "aceptó " + malo);
        }
    }

    @Test
    void elPasoSoloSeAnotaSiLoOmitio() {
        assertEquals("cliente", UserTourService.paso(new UserTourDtos.Request(1, "skipped", " cliente ")));
        assertNull(UserTourService.paso(new UserTourDtos.Request(1, "skipped", " ")));
        assertNull(UserTourService.paso(new UserTourDtos.Request(1, "completed", "cliente")));
    }
}
