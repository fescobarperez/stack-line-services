package com.erp_maya.catalog.service;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Los códigos de barras como llegan de la ficha o de un lector. */
class ProductBarcodesTest {

    @Test
    void sin_espacios_vacios_ni_repetidos() {
        assertEquals(List.of("7401234567890", "abc-1"),
                ProductSaleUnits.codigos(Arrays.asList(" 7401 234567890\n", "", null, "7401234567890", "abc-1", "ABC-1")));
    }

    @Test
    void uno_demasiado_largo_o_demasiados_se_rechazan() {
        assertThrows(IllegalStateException.class, () -> ProductSaleUnits.codigos(List.of("9".repeat(65))));
        assertThrows(IllegalStateException.class,
                () -> ProductSaleUnits.codigos(IntStream.range(0, 21).mapToObj(i -> "C" + i).toList()));
    }
}
