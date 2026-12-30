package com.erp_maya.invoice;

import io.micronaut.serde.annotation.Serdeable;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Un diseño de factura: en qué papel va, con qué base se arma y sus opciones.
 *
 * Hay facturas emitidas con cada base, así que el dibujo de una publicada no se cambia: un
 * aspecto nuevo es otra base ({@code modern2}) y la anterior deja de ofrecerse en {@link #BASES}.
 */
@Serdeable
public record InvoiceStyle(String paper, String base, InvoiceOptions options) {

    public static final String ROLL_80 = "roll_80";
    /** Media carta, acostada: 8.5 × 5.5 pulgadas. */
    public static final String HALF_LETTER = "half_letter";
    public static final String LETTER = "letter";

    public static final String CLASSIC = "classic";
    public static final String MODERN = "modern";
    /** El encabezado sobre una franja de color. En un rollo no: sería una mancha negra. */
    public static final String BAND = "band";

    /** Las bases programadas para cada papel. */
    public static final Map<String, List<String>> BASES = bases();

    /** «Rollo estándar»: el ticket de siempre, el que tiene toda empresa (migración 153). */
    public static final InvoiceStyle STANDARD = new InvoiceStyle(ROLL_80, CLASSIC,
            new InvoiceOptions("#222222", false, false, false, false, true, true, false, false, null, null));

    private static Map<String, List<String>> bases() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put(ROLL_80, List.of(CLASSIC, MODERN));
        m.put(HALF_LETTER, List.of(CLASSIC, MODERN, BAND));
        m.put(LETTER, List.of(CLASSIC, MODERN, BAND));
        return m;
    }

    boolean is(String unaBase) { return unaBase.equals(base); }
}
