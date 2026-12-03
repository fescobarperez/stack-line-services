package com.erp_maya.salud.service;

import com.erp_maya.salud.dto.SuppliesDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Kit por tipo de cita y reporte de consumo de insumos (fase 2d). */
class ConsumoRulesTest {

    private static BigDecimal q(String v) {
        return new BigDecimal(v);
    }

    private static final LocalDate DIA = LocalDate.of(2026, 12, 1);

    @Test
    void kitSinRepetidos() {
        assertNull(ConsumoRules.repetido(List.of(1L, 2L, 3L)));
        assertEquals(2L, ConsumoRules.repetido(List.of(1L, 2L, 3L, 2L)));
    }

    @Test
    void delKitFaltaLoQueNoEstaEnLaLista() {
        assertEquals(List.of(1L, 3L), ConsumoRules.faltanDelKit(List.of(1L, 2L, 3L), List.of(2L, 9L)));
        assertEquals(List.of(), ConsumoRules.faltanDelKit(List.of(1L, 2L), List.of(1L, 2L)));
    }

    @Test
    void reportePorTipoProfesionalYProducto() {
        // Cita 1 y 2: Aplicación IM con la Dra. Ana; la 2 no usó nada.
        // Cita 3: Curación con el Dr. Luis.
        List<ConsumoRules.Cita> citas = List.of(
                new ConsumoRules.Cita(1L, 10L, "Aplicación IM", 7L, "Ana", true),
                new ConsumoRules.Cita(2L, 10L, "Aplicación IM", 7L, "Ana", false),
                new ConsumoRules.Cita(3L, 20L, "Curación", 8L, "Luis", true));
        List<ConsumoRules.Renglon> renglones = List.of(
                new ConsumoRules.Renglon(1L, 100L, q("1.000"), q("2.5000"), q("5.00")),   // jeringa
                new ConsumoRules.Renglon(1L, 101L, q("2.000"), q("0.7500"), q("1.50")),   // torunda
                new ConsumoRules.Renglon(3L, 101L, q("4.000"), q("0.7500"), q("1.50")),
                new ConsumoRules.Renglon(3L, 102L, q("1.000"), q("12.0000"), q("20.00")), // gasa
                new ConsumoRules.Renglon(99L, 100L, q("5.000"), q("2.5000"), q("5.00"))); // de otra cita: no cuenta
        Map<Long, ConsumoRules.Producto> productos = Map.of(
                100L, new ConsumoRules.Producto(100L, "JER-3", "Jeringa 3 ml", "u"),
                101L, new ConsumoRules.Producto(101L, "TOR", "Torunda", "u"),
                102L, new ConsumoRules.Producto(102L, "GAS", "Gasa estéril", "paq"));

        SuppliesDtos.ConsumptionReport r = ConsumoRules.reporte(DIA, DIA, citas, renglones, productos, 50);

        // Costo: cita 1 = 2.5 + 1.5 = 4; cita 3 = 3 + 12 = 15. Venta: 5 + 3 = 8; 6 + 20 = 26.
        assertEquals(new SuppliesDtos.ConsumptionTotals(3, 2, q("19.00"), q("34.00"), q("6.33")), r.totals());

        assertEquals(List.of(
                new SuppliesDtos.ConsumptionRow(20L, "Curación", 1, 1, q("15.00"), q("26.00"), q("15.00")),
                new SuppliesDtos.ConsumptionRow(10L, "Aplicación IM", 2, 1, q("4.00"), q("8.00"), q("2.00"))), r.byType());
        assertEquals(List.of("Luis", "Ana"), r.byProfessional().stream().map(SuppliesDtos.ConsumptionRow::name).toList());

        // Por producto, lo que más cuesta primero; la torunda en dos citas.
        assertEquals(List.of("Gasa estéril", "Torunda", "Jeringa 3 ml"),
                r.byProduct().stream().map(SuppliesDtos.ProductConsumption::name).toList());
        SuppliesDtos.ProductConsumption torunda = r.byProduct().get(1);
        assertEquals(0, q("6").compareTo(torunda.quantity()));
        assertEquals(2, torunda.appointments());
        assertEquals(q("4.50"), torunda.cost());
        assertEquals(q("9.00"), torunda.saleValue());
    }

    @Test
    void sinCostoGuardadoCuentaComoCeroYSeRecortaLaListaDeProductos() {
        List<ConsumoRules.Cita> citas = List.of(new ConsumoRules.Cita(1L, 10L, "Consulta", 7L, "Ana", true));
        List<ConsumoRules.Renglon> renglones = List.of(
                new ConsumoRules.Renglon(1L, 100L, q("1"), null, q("5.00")),
                new ConsumoRules.Renglon(1L, 101L, q("1"), q("1"), q("2.00")));
        SuppliesDtos.ConsumptionReport r = ConsumoRules.reporte(DIA, DIA, citas, renglones, Map.of(), 1);
        assertEquals(q("1.00"), r.totals().cost());
        assertEquals(1, r.byProduct().size());
        assertEquals("Producto 101", r.byProduct().get(0).name());
    }

    @Test
    void sinCitasTodoEnCero() {
        SuppliesDtos.ConsumptionReport r = ConsumoRules.reporte(DIA, DIA, List.of(), List.of(), Map.of(), 50);
        assertEquals(new SuppliesDtos.ConsumptionTotals(0, 0, q("0.00"), q("0.00"), q("0.00")), r.totals());
        assertEquals(List.of(), r.byType());
    }
}
