package com.erp_maya.invoice;

import io.micronaut.serde.annotation.Serdeable;

/**
 * Dónde va «ANULADA» cuando el diseño la saca de su lugar. Va en porcentajes de lo que se imprime
 * del papel, sin sus márgenes: así vale también para un rollo, que mide lo que la venta.
 *
 * @param x     el centro de la palabra, de izquierda a derecha
 * @param y     el centro de la palabra, de arriba abajo; en una hoja, de la primera
 * @param size  su ancho
 * @param angle grados, a favor del reloj
 */
@Serdeable
public record InvoiceMark(double x, double y, int size, int angle) {

    public boolean valido() {
        return x >= 0 && x <= 100 && y >= 0 && y <= 100 && size >= 1 && size <= 100 && angle >= -180 && angle <= 180;
    }
}
