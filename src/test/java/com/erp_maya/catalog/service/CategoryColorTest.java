package com.erp_maya.catalog.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Color de fondo del ícono de la categoría: #RRGGBB, vacío = sin color. */
class CategoryColorTest {

    @Test
    void un_hexadecimal_se_guarda_en_mayusculas() {
        assertEquals("#1E88E5", CategoryService.color("#1e88e5"));
        assertEquals("#43A047", CategoryService.color("  #43A047 "));
    }

    @Test
    void vacio_es_sin_color() {
        assertNull(CategoryService.color(null));
        assertNull(CategoryService.color(""));
        assertNull(CategoryService.color("   "));
    }

    @Test
    void lo_que_el_front_no_sabe_pintar_se_rechaza() {
        for (String malo : new String[] {"azul", "#12345", "#1234567", "1E88E5", "#GGGGGG", "rgb(0,0,0)"}) {
            IllegalStateException e = assertThrows(IllegalStateException.class, () -> CategoryService.color(malo), malo);
            assertEquals("El color de la categoría debe ser un hexadecimal como #1E88E5", e.getMessage());
        }
    }
}
