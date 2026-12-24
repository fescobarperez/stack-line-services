package com.erp_maya;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.TimeZone;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** El servidor corre en UTC; el ERP tiene que contar los días de Guatemala. */
class HoraDeGuatemalaTest {

    private final TimeZone original = TimeZone.getDefault();

    @AfterEach
    void restaurar() {
        TimeZone.setDefault(original);
    }

    @Test
    void unaVentaDeLaNocheDel31SigueSiendoDeEseMes() {
        // 31 de diciembre, 21:30 en Guatemala.
        Instant noche = Instant.parse("2027-01-01T03:30:00Z");
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        assertEquals(LocalDate.of(2027, 1, 1), LocalDate.ofInstant(noche, ZoneId.systemDefault()));

        Application.usarHoraDeGuatemala();

        assertEquals("America/Guatemala", ZoneId.systemDefault().getId());
        assertEquals(LocalDate.of(2026, 12, 31), LocalDate.ofInstant(noche, ZoneId.systemDefault()));
    }
}
