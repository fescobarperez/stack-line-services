package com.erp_maya.notification.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Qué avisos salen, a quién y con cuántos días. */
class AvisosRulesTest {

    private static final List<String> TODO = List.of("base", "pos", "fel", "purchases", "quotes", "commercial", "salud",
            "inventory_plus", "accounting");
    private static final AvisosRules.Config SIN_AJUSTES = AvisosRules.config(Map.of());

    @Test
    void sinAjustesSalenTodosConLosValoresPorDefecto() {
        assertEquals(new AvisosRules.Config(Set.of(), 7, 3, 3, BigDecimal.ZERO, 15, 80, 80, 5), SIN_AJUSTES);
    }

    @Test
    void laEmpresaApagaAvisosYCambiaLosDias() {
        AvisosRules.Config c = AvisosRules.config(Map.of(AvisosRules.DISABLED, "quote_new, cash_open,,inventado",
                AvisosRules.PAYABLE_DAYS, "15", AvisosRules.QUOTE_DAYS, "0", AvisosRules.RECENT_DAYS, "0", AvisosRules.CASH_MIN, "25.50"));
        // Los días recientes no bajan de 1: con 0 una decisión de anoche no saldría nunca.
        assertEquals(new AvisosRules.Config(Set.of("quote_new", "cash_open"), 15, 0, 1, new BigDecimal("25.50"), 15, 80, 80, 5), c);
        assertFalse(AvisosRules.toca("quote_new", c, Set.of("*"), TODO));
        assertTrue(AvisosRules.toca("quote_change", c, Set.of("*"), TODO));
    }

    @Test
    void loQueNoSeEntiendeUsaElValorPorDefecto() {
        assertEquals(SIN_AJUSTES, AvisosRules.config(Map.of(AvisosRules.PAYABLE_DAYS, "-3", AvisosRules.QUOTE_DAYS, "tres",
                AvisosRules.RECENT_DAYS, "", AvisosRules.CASH_MIN, "mucho")));
    }

    @Test
    void losPorcentajesYElDiaDeConciliacionTienenLimites() {
        AvisosRules.Config c = AvisosRules.config(Map.of(AvisosRules.PROJECT_PCT, "150", AvisosRules.BUDGET_PCT, "0",
                AvisosRules.RECONCILE_DAY, "31", AvisosRules.PACKAGE_DAYS, "30"));
        assertEquals(List.of(100, 1, 28, 30), List.of(c.pctProyecto(), c.pctPresupuesto(), c.diaConciliacion(), c.diasPaquete()));
    }

    @Test
    void cadaModuloNuevoPideSuPropiaPantalla() {
        Map.of("credit_note_fel", "returns", "transfer_transit", "transfers", "project_cost", "projects", "count_open", "stockcount",
                "budget_execution", "presupuestos", "bank_unreconciled", "bankrec", "package_expiring", "salud_billing").forEach((aviso, pantalla) -> {
            assertTrue(AvisosRules.toca(aviso, SIN_AJUSTES, Set.of(pantalla + "|ver"), TODO), aviso);
            assertFalse(AvisosRules.toca(aviso, SIN_AJUSTES, Set.of("inventory|ver", "quotes|ver", "accounting|ver", "agenda|ver"), TODO), aviso);
            assertFalse(AvisosRules.toca(aviso, SIN_AJUSTES, Set.of("*"), List.of("base")), aviso);
        });
    }

    @Test
    void soloConElPermisoDeSuPantalla() {
        assertTrue(AvisosRules.toca("payable_due", SIN_AJUSTES, Set.of("cxp|ver"), TODO));
        assertFalse(AvisosRules.toca("payable_due", SIN_AJUSTES, Set.of("purchases|ver"), TODO));
        // Facturación se ve con cualquiera de los dos.
        assertTrue(AvisosRules.toca("fel_pending", SIN_AJUSTES, Set.of("fel|ver"), TODO));
        assertTrue(AvisosRules.toca("fel_pending", SIN_AJUSTES, Set.of("billing|ver"), TODO));
        assertFalse(AvisosRules.toca("fel_pending", SIN_AJUSTES, Set.of("pos|ver"), TODO));
        assertTrue(AvisosRules.toca("fel_rejected", SIN_AJUSTES, Set.of("billing|ver"), TODO));
    }

    @Test
    void loQueRespondioUnPacientePideTambienVerElExpediente() {
        assertFalse(AvisosRules.toca("followup_worse", SIN_AJUSTES, Set.of("salud_followup|ver"), TODO));
        assertTrue(AvisosRules.toca("followup_worse", SIN_AJUSTES, Set.of("salud_followup|ver", "clinical_record|ver"), TODO));
        assertTrue(AvisosRules.toca("followup_overdue", SIN_AJUSTES, Set.of("salud_followup|ver"), TODO));
    }

    @Test
    void sinElModuloEnElPlanNoSaleNiAlAdministrador() {
        assertFalse(AvisosRules.toca("appointment_new", SIN_AJUSTES, Set.of("*"), List.of("base", "pos")));
        assertTrue(AvisosRules.toca("cash_open", SIN_AJUSTES, Set.of("*"), List.of("base", "pos")));
        assertTrue(AvisosRules.toca("inventory", SIN_AJUSTES, Set.of("*"), List.of("base")));
    }

    @Test
    void lasAutorizacionesNoDependenDeUnaPantalla() {
        assertTrue(AvisosRules.toca("auth_resolved", SIN_AJUSTES, Set.of(), List.of("base")));
    }
}
