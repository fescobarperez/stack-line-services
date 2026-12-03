package com.erp_maya.inventory.service;

import com.erp_maya.inventory.dto.StockDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El resumen diario de alertas por WhatsApp: configuración, cuándo toca y qué dice. */
class AvisoInventarioRulesTest {

    private static StockDtos.AlertItem alerta(String tipo, String producto, String lote, Long dias, String cantidad,
                                              String minimo, String sucursal, String ubicacion) {
        return new StockDtos.AlertItem(tipo + producto, tipo, "danger", 1L, "SKU", producto, "u", 1L, sucursal,
                ubicacion == null ? null : 7L, ubicacion, lote == null ? null : 3L, lote, null, dias,
                new BigDecimal(cantidad), minimo == null ? null : new BigDecimal(minimo), null);
    }

    @Test
    void sinAjustesQuedaApagadoConLosValoresPorDefecto() {
        AvisoInventarioRules.Config c = AvisoInventarioRules.config(Map.of());
        assertFalse(c.activo());
        assertEquals(7, c.hora());
        assertEquals(Set.of(1, 2, 3, 4, 5, 6), c.dias());
        assertEquals("inventory|ver", c.permiso());
        assertEquals(Set.of("expired", "expiring", "below_min", "reorder"), c.tipos());
    }

    @Test
    void losAjustesDeLaEmpresaMandan() {
        AvisoInventarioRules.Config c = AvisoInventarioRules.config(Map.of(
                AvisoInventarioRules.ENABLED, "true", AvisoInventarioRules.HOUR, "9",
                AvisoInventarioRules.DAYS, "1, 3,9", AvisoInventarioRules.PERMISSION, "salud_supplies|ver",
                AvisoInventarioRules.TYPES, "expired,raro"));
        assertTrue(c.activo());
        assertEquals(9, c.hora());
        assertEquals(Set.of(1, 3), c.dias());
        assertEquals("salud_supplies|ver", c.permiso());
        assertEquals(Set.of("expired"), c.tipos());
        // Una hora o un permiso que no se entienden, por defecto.
        AvisoInventarioRules.Config mal = AvisoInventarioRules.config(Map.of(AvisoInventarioRules.HOUR, "25",
                AvisoInventarioRules.PERMISSION, "inventario"));
        assertEquals(7, mal.hora());
        assertEquals("inventory|ver", mal.permiso());
    }

    @Test
    void tocaUnDiaConfiguradoDesdeLaHora() {
        AvisoInventarioRules.Config c = AvisoInventarioRules.config(Map.of(AvisoInventarioRules.ENABLED, "true"));
        // 1/12/2026 es martes.
        assertFalse(AvisoInventarioRules.toca(LocalDateTime.of(2026, 12, 1, 6, 59), c));
        assertTrue(AvisoInventarioRules.toca(LocalDateTime.of(2026, 12, 1, 7, 0), c));
        assertTrue(AvisoInventarioRules.toca(LocalDateTime.of(2026, 12, 1, 22, 15), c));
        assertFalse(AvisoInventarioRules.toca(LocalDateTime.of(2026, 12, 6, 9, 0), c), "domingo no");
        assertFalse(AvisoInventarioRules.toca(LocalDateTime.of(2026, 12, 1, 9, 0), AvisoInventarioRules.config(Map.of())));
    }

    @Test
    void elResumenYElDetalle() {
        List<StockDtos.AlertItem> items = List.of(
                alerta("expired", "Vacuna", "A1", -5L, "4", null, "Central", null),
                alerta("expired", "Jeringa", "J1", -1L, "2", null, "Central", "Consultorio 1"),
                alerta("expiring", "Gasa", "G1", 0L, "3", null, "Norte", null),
                alerta("below_min", "Guantes", null, null, "1", "10", "Central", "Consultorio 1"),
                alerta("attention", "Torunda", "T1", 60L, "9", null, "Central", null));
        AvisoInventarioRules.Config c = AvisoInventarioRules.config(Map.of());
        List<StockDtos.AlertItem> cuentan = AvisoInventarioRules.filtrar(items, c);
        assertEquals(4, cuentan.size(), "«atención» no cuenta por defecto");
        assertEquals("2 lotes vencidos, 1 por vencer y 1 insumo bajo el mínimo", AvisoInventarioRules.resumen(cuentan));
        List<String> detalle = AvisoInventarioRules.detalle(cuentan);
        assertEquals("Vacuna (lote A1): venció hace 5 días · Central · Bodega", detalle.get(0));
        assertEquals("Gasa (lote G1): vence hoy · Norte · Bodega", detalle.get(2));
        assertEquals("Guantes: quedan 1 (mínimo 10) · Central · Consultorio 1", detalle.get(3));
        assertEquals("sin alertas", AvisoInventarioRules.resumen(List.of()));
    }

    @Test
    void laFechaEnEspanol() {
        assertEquals("martes 1 de diciembre", AvisoInventarioRules.fecha(LocalDate.of(2026, 12, 1)));
    }
}
