package com.erp_maya.loyalty.service;

import com.erp_maya.loyalty.dto.LoyaltyDtos.Bonus;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Bonuses;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Program;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Tier;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoyaltyRulesTest {

    private static final Program P = LoyaltyProgramService.POR_DEFECTO;
    private static final LocalDate MARTES = LocalDate.of(2026, 12, 22);
    private static final LocalDate DOMINGO = LocalDate.of(2026, 12, 20);

    @Test
    void losPuntosSonEnterosHaciaAbajo() {
        assertEquals(10, LoyaltyRules.puntos(P, n("109.99"), BigDecimal.ONE));
        assertEquals(13, LoyaltyRules.puntos(P, n("109.99"), n("1.25")));
        assertEquals(0, LoyaltyRules.puntos(P, n("0"), n("2")));
    }

    @Test
    void elNivelSaleDeLoGanado() {
        assertEquals("basico", LoyaltyRules.nivel(P, 499).code());
        assertEquals("plata", LoyaltyRules.nivel(P, 500).code());
        assertEquals("platino", LoyaltyRules.nivel(P, 90_000).code());
        assertEquals("basico", LoyaltyRules.nivel(P, -20).code(), "una anulación puede dejarlo en negativo");
    }

    @Test
    void valeElMayorDeLosBonosActivosYNoSeSuman() {
        assertEquals(BigDecimal.ONE, LoyaltyRules.bono(P, DOMINGO, DOMINGO.minusYears(30), true), "vienen apagados");
        Program con = conBonos(new Bonuses(new Bonus(true, n("2")), new Bonus(true, n("3")), new Bonus(true, n("1.5"))));
        assertEquals(BigDecimal.ONE, LoyaltyRules.bono(con, MARTES, null, false));
        assertEquals(n("1.5"), LoyaltyRules.bono(con, MARTES, null, true));
        assertEquals(n("2"), LoyaltyRules.bono(con, DOMINGO, null, true));
        assertEquals(n("3"), LoyaltyRules.bono(con, DOMINGO, DOMINGO.minusYears(30), true));
    }

    @Test
    void elVeintinueveDeFebreroSeCelebraElVeintiocho() {
        LocalDate nacio = LocalDate.of(2000, 2, 29);
        assertTrue(LoyaltyRules.cumple(nacio, LocalDate.of(2027, 2, 28)));
        assertFalse(LoyaltyRules.cumple(nacio, LocalDate.of(2028, 2, 28)));
        assertTrue(LoyaltyRules.cumple(nacio, LocalDate.of(2028, 2, 29)));
    }

    @Test
    void lasNotasDeCreditoDeshacenSuParteSinPerderPuntosPorRedondeo() {
        // Una venta de Q 100 que dio 10 puntos, devuelta en tercios.
        int primera = LoyaltyRules.porDeshacer(10, n("100"), n("33.33"), 0);
        int segunda = LoyaltyRules.porDeshacer(10, n("100"), n("66.66"), primera);
        int tercera = LoyaltyRules.porDeshacer(10, n("100"), n("100"), primera + segunda);
        assertEquals(List.of(3, 3, 4), List.of(primera, segunda, tercera));
        assertEquals(0, LoyaltyRules.porDeshacer(0, n("100"), n("100"), 0));
    }

    @Test
    void elValorDelCanjeNoPasaDeDosDecimales() {
        assertEquals(n("15.50"), LoyaltyRules.valor(P, 155));
        assertEquals(n("0.33"), LoyaltyRules.valor(new Program(n("1"), n("0.0333"), 0, false, P.tiers(), P.bonuses()), 10));
    }

    // ── Configuración ──

    @Test
    void losNivelesSeOrdenanYLosNuevosRecibenSuCodigo() {
        Program p = LoyaltyProgramService.validar(conNiveles(
                new Tier(null, "Oro Especial", 900, n("2")), new Tier("basico", "Básico", 0, n("1")),
                new Tier("", "Oro especial", 2000, n("3"))));
        assertEquals(List.of("basico", "oro-especial", "oro-especial-2"), p.tiers().stream().map(Tier::code).toList());
    }

    @Test
    void noSeGuardanReglasImposibles() {
        assertThrows(IllegalStateException.class, () -> LoyaltyProgramService.validar(conNiveles(new Tier("a", "A", 10, n("1")))));
        assertThrows(IllegalStateException.class, () -> LoyaltyProgramService.validar(conNiveles(
                new Tier("a", "A", 0, n("1")), new Tier("b", "B", 0, n("2")))));
        assertThrows(IllegalStateException.class, () -> LoyaltyProgramService.validar(
                new Program(n("-1"), n("0.1"), 0, false, P.tiers(), P.bonuses())));
        assertThrows(IllegalStateException.class, () -> LoyaltyProgramService.validar(conBonos(
                new Bonuses(new Bonus(true, n("0.5")), P.bonuses().birthday(), P.bonuses().firstOfMonth()))),
                "un bono no puede dar menos puntos");
    }

    @Test
    void lasReglasSeLeenComoSeGuardaron() throws Exception {
        ObjectMapper json = new ObjectMapper();
        assertEquals(P.tiers(), List.of(json.readValue(json.writeValueAsString(P.tiers()), Tier[].class)));
        assertEquals(P.bonuses(), json.readValue(json.writeValueAsString(P.bonuses()), Bonuses.class));
    }

    private static Program conNiveles(Tier... t) {
        return new Program(P.pointsPerQ10(), P.pointValue(), 0, false, List.of(t), P.bonuses());
    }

    private static Program conBonos(Bonuses b) {
        return new Program(P.pointsPerQ10(), P.pointValue(), 0, false, P.tiers(), b);
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }
}
