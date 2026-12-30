package com.erp_maya.invoice;

import io.micronaut.core.annotation.Nullable;

/** El color lo elige una persona y puede ser cualquiera: aquí se asegura que la factura se siga leyendo. */
public final class InvoiceColor {

    static final String TINTA = "#1c1c1c";
    private static final String BLANCO = "#ffffff";
    /** El mínimo de contraste de la WCAG para texto grande; el color solo va en títulos y encabezados. */
    private static final double CONTRASTE_MINIMO = 3;

    private InvoiceColor() {}

    public static boolean valido(@Nullable String color) {
        return color != null && color.matches("#[0-9a-fA-F]{6}");
    }

    /** Para escribir encima de una franja de ese color. */
    static String sobre(String fondo) {
        return contraste(BLANCO, fondo) >= contraste(TINTA, fondo) ? BLANCO : TINTA;
    }

    /** Para escribir con ese color sobre el papel: uno muy claro no se leería. */
    static String enPapel(String color) {
        return contraste(color, BLANCO) >= CONTRASTE_MINIMO ? color : TINTA;
    }

    private static double contraste(String a, String b) {
        double x = luminancia(a);
        double y = luminancia(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    private static double luminancia(String color) {
        int n = Integer.parseInt(color.substring(1), 16);
        return 0.2126 * lineal(n >> 16 & 255) + 0.7152 * lineal(n >> 8 & 255) + 0.0722 * lineal(n & 255);
    }

    private static double lineal(int canal) {
        double c = canal / 255.0;
        return c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
    }
}
