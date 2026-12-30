package com.erp_maya.catalog.service;

import java.math.BigDecimal;

/**
 * «Se vende de a»: de cuánto en cuánto se vende un producto. Un martillo de a 1;
 * un cable de a 0.5 metros; clavos de a 0.25 libras. La pantalla revisa lo mismo
 * (maya-ui/src/lib/cantidades.js, con los mismos casos de prueba).
 */
public final class SellStep {

    /** Los decimales que guardan las existencias y los renglones de venta. */
    public static final int DECIMALES = 3;
    private static final BigDecimal MAX = new BigDecimal("1000000");

    private SellStep() {}

    /** El paso como se guarda. Rechaza cero, negativos y más decimales de los que se guardan. */
    public static BigDecimal valido(BigDecimal paso) {
        if (paso.signum() <= 0) throw new IllegalStateException("«Se vende de a» debe ser mayor que cero");
        if (decimales(paso) > DECIMALES) throw new IllegalStateException("«Se vende de a» admite hasta 3 decimales");
        if (paso.compareTo(MAX) > 0) throw new IllegalStateException("«Se vende de a» es demasiado grande");
        return paso.setScale(DECIMALES);
    }

    /** ¿La cantidad es una que se puede guardar? Mayor que cero y hasta tres decimales. */
    public static void revisarCantidad(String producto, BigDecimal cantidad) {
        if (cantidad.signum() <= 0) {
            throw new IllegalStateException("La cantidad de " + producto + " debe ser mayor que cero");
        }
        if (decimales(cantidad) > DECIMALES) {
            throw new IllegalStateException("La cantidad de " + producto + " admite hasta 3 decimales");
        }
    }

    /** ¿Se puede vender esa cantidad de ese producto? */
    public static void revisar(String producto, BigDecimal cantidad, BigDecimal paso) {
        revisarCantidad(producto, cantidad);
        BigDecimal p = paso == null || paso.signum() <= 0 ? BigDecimal.ONE : paso;
        if (cantidad.remainder(p).signum() == 0) return;
        throw new IllegalStateException(p.compareTo(BigDecimal.ONE) == 0
                ? producto + " se vende por unidad entera"
                : producto + " se vende de " + plano(p) + " en " + plano(p));
    }

    private static int decimales(BigDecimal v) {
        return Math.max(0, v.stripTrailingZeros().scale());
    }

    private static String plano(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
