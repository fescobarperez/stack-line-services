package com.erp_maya.pricing.service;

import com.erp_maya.catalog.dto.ProductRequest.VolumePrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Un precio por volumen que nunca se cobraría se avisa al guardar. */
class VolumePricesTest {

    @Test
    void cadaEscalonBajaElPrecio() {
        assertDoesNotThrow(() -> revisar());
        assertDoesNotThrow(() -> revisar(v("100", "5.25"), v("12", "5.90")), "el orden en que se escriben no importa");
        assertEquals("Desde 12, el precio de Clavo debe ser menor que Q 6.50, que es el público", error(v("12", "6.50")));
        assertEquals("Desde 100, el precio de Clavo debe ser menor que Q 5.90, que es el de menos cantidad",
                error(v("100", "6"), v("12", "5.90")));
    }

    @Test
    void loQueNoSePuedeGuardar() {
        assertEquals("Completa la cantidad y el precio por volumen de Clavo", error(v("12", null)));
        assertEquals("Completa la cantidad y el precio por volumen de Clavo", error(v(null, "5")));
        assertEquals("La cantidad de Clavo en su precio por volumen debe ser mayor que cero", error(v("0", "5")));
        assertEquals("La cantidad de Clavo en su precio por volumen admite hasta 3 decimales", error(v("1.0001", "5")));
        assertEquals("El precio por volumen de Clavo debe ser mayor que cero", error(v("12", "0.001")));
        assertEquals("Clavo tiene dos precios desde 12; deja uno", error(v("12", "5.90"), v("12.0", "5.80")));
        assertEquals("Un producto admite hasta 10 precios por volumen en cada unidad",
                error(Collections.nCopies(11, v("1", "1")).toArray(VolumePrice[]::new)));
    }

    private static String error(VolumePrice... pedidos) {
        return assertThrows(IllegalStateException.class, () -> revisar(pedidos)).getMessage();
    }

    private static void revisar(VolumePrice... pedidos) {
        VolumePrices.revisar("Clavo", new BigDecimal("6.50"), List.of(pedidos));
    }

    private static VolumePrice v(String desde, String precio) {
        return new VolumePrice(desde == null ? null : new BigDecimal(desde), precio == null ? null : new BigDecimal(precio));
    }
}
