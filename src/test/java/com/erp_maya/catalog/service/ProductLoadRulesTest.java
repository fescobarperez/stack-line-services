package com.erp_maya.catalog.service;

import com.erp_maya.catalog.service.ProductLoadRules.Catalog;
import com.erp_maya.catalog.service.ProductLoadRules.Decision;
import com.erp_maya.catalog.service.ProductLoadRules.Existing;
import com.erp_maya.catalog.service.ProductLoadRules.SaveCode;
import com.erp_maya.catalog.service.ProductLoadRules.UnitNow;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Qué se hace con cada fila del archivo. */
class ProductLoadRulesTest {

    private final Catalog catalogo = catalogo();
    private final Map<String, Integer> archivo = new HashMap<>();

    @Test
    void el_codigo_decide_y_lo_vacio_no_se_toca() {
        Decision nuevo = fila("sku", "TOR-1", "name", "Tornillo  1/2\n", "price", "Q 1,250.505", "cost", "0.3", "stock", "40", "unit", "lb", "category", "PLOMERÍA");
        assertEquals("create", nuevo.action());
        assertEquals("Tornillo 1/2", nuevo.save().name());
        assertEquals("1250.51", nuevo.save().price().toPlainString());
        assertEquals("Libra", nuevo.save().unit(), "la del catálogo de unidades");
        assertEquals("0.250", nuevo.save().sellStep().toPlainString(), "como dice su unidad");
        assertNull(nuevo.newCategory(), "Plomeria ya existe, sin tilde");
        igual("40", nuevo.opening());
        igual("12", nuevo.openingValue());
        assertNull(nuevo.note());

        Decision precio = fila("sku", "cla-1", "price", "7");
        assertEquals("update", precio.action());
        assertEquals(1L, precio.productId(), "solo cambia en mayúsculas: es el mismo");
        assertEquals("CLA-1", precio.save().sku());
        igual("7", precio.save().price());
        assertNull(precio.save().name());
        assertNull(precio.save().cost());
        assertTrue(precio.save().codes().isEmpty());
    }

    @Test
    void lo_que_ya_esta_igual_no_se_guarda_otra_vez() {
        Decision igual = fila("sku", "CLA-1", "name", "Clavo", "brand", "Truper", "category", "plomeria", "unit", "LB", "price", "6.50", "cost", "5",
                "minStock", "10", "sellStep", "0.25", "barcodes", "7501", "unit1", "qq", "unit1Factor", "100", "unit1Barcodes", "7502", "stock", "500");
        assertEquals("same", igual.action());
        assertNull(igual.save());
        assertTrue(igual.stockSkipped());
        assertEquals("Ya tiene movimientos en Central: su existencia no cambia", igual.note());
    }

    @Test
    void dice_todo_lo_que_hay_que_corregir() {
        assertEquals("Falta el código", fila("name", "Sin código").message());
        assertEquals("Falta el nombre: el código no existe y sería un producto nuevo", fila("sku", "X-1", "price", "1").message());
        assertEquals("El precio no es un número: 12,5. Escríbelo como 1250.50. El costo no puede ser negativo: -3. «Se vende de a» admite hasta 3 decimales",
                fila("sku", "X-2", "name", "X", "price", "12,5", "cost", "-3", "sellStep", "0.0625").message());
        assertEquals("Excel cambió el código a 7.50106E+12: pon la columna como Texto y vuelve a escribirlo", fila("sku", "7.50106E+12", "name", "X").message());
        assertEquals("Excel cambió a fecha «Se vende de a»: escríbelo con decimales, como 0.5",
                fila("sku", "X-3", "name", "X", "sellStep", "02/01/2026").message());
        assertEquals("El nombre admite hasta 200 caracteres y tiene 201", fila("sku", "X-4", "name", "x".repeat(201)).message());
        assertEquals("El nombre es una fórmula con error: #N/A. El código de barras es una fórmula con error: #¡REF!",
                fila("sku", "X-6", "name", "#N/A", "barcodes", "#¡REF!").message());
        assertEquals("create", fila("sku", "X-7", "name", "Lija #100").action());
        assertTrue(fila("sku", "REV-1", "price", "3").message().contains("Por revisar"));
        assertEquals("error", fila("sku", "X-5", "name", "X", "price", "abc").action());
    }

    @Test
    void un_codigo_dice_un_solo_producto() {
        assertEquals("El código de barras 7501 ya es de Clavo", fila("sku", "N-1", "name", "N", "barcodes", "7501").message());
        assertEquals("El código de barras cla-1 es el código de Clavo", fila("sku", "N-2", "name", "N", "barcodes", "cla-1").message());
        assertEquals("El código 7502 es el código de barras de Clavo", fila("sku", "7502", "name", "N").message());
        assertEquals("El código 90 está en dos unidades del producto; déjalo en una".replace("código", "código de barras"),
                fila("sku", "N-3", "name", "N", "barcodes", "90", "unit1", "Caja", "unit1Factor", "12", "unit1Barcodes", "90").message());

        assertEquals("create", decidir(10, "sku", "A-1", "name", "A", "barcodes", "801; 802").action());
        assertEquals("El código a-1 ya está en la fila 10", decidir(11, "sku", "a-1", "name", "Otra vez").message());
        assertEquals("El código de barras 802 ya está en la fila 10", decidir(12, "sku", "A-2", "name", "B", "barcodes", "802").message());
        assertEquals("El código 801 ya está en la fila 10", decidir(13, "sku", "801", "name", "C").message());
        // El mismo código en las dos columnas es lo normal en una ferretería.
        assertEquals("create", decidir(14, "sku", "803", "name", "D", "barcodes", "803").action());
    }

    @Test
    void los_codigos_y_las_unidades_se_agregan() {
        Decision d = fila("sku", "CLA-1", "barcodes", "7501, 7509", "unit1", "Quintal", "unit1Price", "600", "unit2", "Caja", "unit2Factor", "50");
        assertEquals(List.of(new SaveCode("7509", null)), d.save().codes());
        assertEquals(List.of("Quintal", "Caja"), d.save().units().stream().map(ProductLoadRules.SaveUnit::name).toList());
        igual("100", d.save().units().get(0).factor());
        igual("600", d.save().units().get(0).price());
        assertNull(d.save().units().get(1).price());

        assertEquals("Escribe cuánto trae Caja: un número mayor que cero", fila("sku", "CLA-1", "unit1", "Caja").message());
        assertEquals("Falta el nombre de la unidad de venta 2", fila("sku", "CLA-1", "unit2Factor", "3").message());
        assertEquals("Libra ya es la unidad de la existencia; no hace falta agregarla", fila("sku", "CLA-1", "unit1", "lb", "unit1Factor", "3").message());
        assertEquals("Quintal ya es la unidad de la existencia; no hace falta agregarla", fila("sku", "CLA-1", "unit", "quintal").message());
        igual("0.0625", fila("sku", "N-9", "name", "N", "unit1", "Onza", "unit1Factor", "1/16", "sellStep", "1/4").save().units().get(0).factor());
        // El código pasa de la pieza a su quintal.
        assertEquals(List.of(new SaveCode("7501", "Quintal")), fila("sku", "CLA-1", "unit1", "qq", "unit1Barcodes", "7501").save().codes());
    }

    @Test
    void la_existencia_solo_entra_donde_no_se_ha_movido() {
        Decision sinMover = fila("sku", "SER-2", "stock", "5");
        assertEquals("update", sinMover.action());
        igual("5", sinMover.opening());
        igual("40", sinMover.openingValue());
        assertTrue(fila("sku", "SER-1", "stock", "5").note().startsWith("No lleva existencias"));
        Decision sinCosto = fila("sku", "N-5", "name", "N", "price", "3", "stock", "5");
        assertEquals("No tiene costo: su existencia entra sin valor", sinCosto.note());
        igual("5", sinCosto.opening());
        assertNull(fila("sku", "N-6", "name", "N", "price", "3", "stock", "0").opening());
    }

    @Test
    void avisa_lo_raro_sin_detenerlo() {
        Decision d = fila("sku", "N-7", "name", "N", "price", "3", "cost", "5", "unit", "Cubeta", "category", "Pinturas");
        assertEquals("El precio es menor que el costo", d.note());
        assertEquals("Cubeta", d.newUnit());
        assertEquals("Pinturas", d.newCategory());
        assertEquals("No tiene precio de venta", fila("sku", "N-8", "name", "N").note());
        assertEquals("Unidad", fila("sku", "N-10", "name", "N").save().unit());
        assertNull(fila("sku", "N-11", "name", "N").newUnit());
        assertFalse(fila("sku", "CLA-1", "price", "8").stockSkipped());
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static Catalog catalogo() {
        Catalog c = new Catalog("Central");
        c.addCategory(5L, "Plomeria");
        c.addUnit("LB", "Libra", "lb", new BigDecimal("0.250"));
        c.addUnit("QQ", "Quintal", "qq", BigDecimal.ONE);
        c.add(producto(1L, "CLA-1", "Clavo", "Truper", 5L, "Libra", true, null, true,
                List.of(new UnitNow(9L, "Quintal", new BigDecimal("100.000000"), null, BigDecimal.ONE)), new HashMap<>(Map.of("7502", 9L)) {{ put("7501", null); }}));
        c.add(producto(2L, "SER-1", "Instalación", null, null, "Unidad", false, null, false, List.of(), Map.of()));
        c.add(producto(3L, "SER-2", "Llave", null, null, "Unidad", true, null, false, List.of(), Map.of()));
        c.add(producto(4L, "REV-1", "Propuesto", null, null, "Unidad", true, "pending", false, List.of(), Map.of()));
        return c;
    }

    private static Existing producto(Long id, String sku, String nombre, String marca, Long categoria, String unidad, boolean existencias,
                                     String revision, boolean movido, List<UnitNow> unidades, Map<String, Long> codigos) {
        return new Existing(id, sku, nombre, marca, categoria, unidad, new BigDecimal("6.50"), new BigDecimal("5.0000"),
                id == 3L ? new BigDecimal("8") : null, new BigDecimal("10.000"), new BigDecimal("0.250"), true, existencias, false, revision, movido, unidades, codigos);
    }

    private Decision fila(String... celdas) {
        return decidir(2, celdas, null);
    }

    private Decision decidir(int numero, String... celdas) {
        return decidir(numero, celdas, archivo);
    }

    private Decision decidir(int numero, String[] celdas, Map<String, Integer> vistos) {
        Map<String, String> m = new LinkedHashMap<>();
        for (int i = 0; i < celdas.length; i += 2) m.put(celdas[i], celdas[i + 1]);
        return ProductLoadRules.decide(numero, m, catalogo, vistos);
    }

    private static void igual(String esperado, BigDecimal v) {
        assertEquals(0, new BigDecimal(esperado).compareTo(v), "se esperaba " + esperado + " y dio " + v);
    }
}
