package com.erp_maya.salud.service;

import com.erp_maya.salud.dto.SuppliesDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Vacunas al carnet desde los insumos de la cita (fase 5, mejora 1). */
class VacunaRulesTest {

    private static SuppliesDtos.UsedLot usado(Long id, String code, LocalDate vence) {
        return new SuppliesDtos.UsedLot(id, code, vence, BigDecimal.ONE);
    }

    @Test
    void unLoteSeAnotaConSuIdYVencimiento() {
        VacunaRules.Lote l = VacunaRules.lote(List.of(usado(7L, "INF-24A", LocalDate.of(2027, 3, 31))));
        assertEquals(7L, l.lotId());
        assertEquals("INF-24A", l.code());
        assertEquals(LocalDate.of(2027, 3, 31), l.expiry());
    }

    @Test
    void variosLotesJuntanCodigosYTomanElVencimientoMasCercano() {
        VacunaRules.Lote l = VacunaRules.lote(List.of(
                usado(7L, "A1", LocalDate.of(2027, 5, 1)),
                usado(8L, "B2", LocalDate.of(2027, 2, 1)),
                usado(9L, "A1", null)));
        assertNull(l.lotId());
        assertEquals("A1, B2", l.code());
        assertEquals(LocalDate.of(2027, 2, 1), l.expiry());
    }

    @Test
    void sinLotesQuedaVacio() {
        assertEquals(new VacunaRules.Lote(null, null, null), VacunaRules.lote(List.of()));
        assertEquals(new VacunaRules.Lote(null, null, null),
                VacunaRules.lote(List.of(new SuppliesDtos.UsedLot(null, null, null, BigDecimal.ONE))));
    }

    @Test
    void codigosLargosSeRecortanALoQueCabe() {
        VacunaRules.Lote l = VacunaRules.lote(List.of(
                usado(1L, "LOTE-0000000001", null), usado(2L, "LOTE-0000000002", null),
                usado(3L, "LOTE-0000000003", null)));
        assertEquals(VacunaRules.MAX_LOTE, l.code().length());
        assertTrue(l.code().endsWith("…"));
    }

    @Test
    void elNombreEsElDelProducto() {
        assertEquals("Influenza tetravalente", VacunaRules.nombre("  Influenza tetravalente "));
        assertEquals("Vacuna", VacunaRules.nombre(" "));
        assertEquals(VacunaRules.MAX_NOMBRE, VacunaRules.nombre("x".repeat(300)).length());
    }

    @Test
    void laFechaEsLaDeLaCitaEnHoraDeGuatemala() {
        // 1 de diciembre a las 23:30 en Guatemala = 2 de diciembre 05:30 UTC.
        Instant cita = Instant.parse("2026-12-02T05:30:00Z");
        Instant cierre = Instant.parse("2026-12-03T15:00:00Z");
        assertEquals(LocalDate.of(2026, 12, 1), VacunaRules.dia(cita, cierre));
        assertEquals(LocalDate.of(2026, 12, 3), VacunaRules.dia(null, cierre));
    }
}
