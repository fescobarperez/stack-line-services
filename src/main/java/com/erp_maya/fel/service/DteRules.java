package com.erp_maya.fel.service;

import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

/** Lo que la SAT exige de un DTE y no depende del certificador. Solo cálculo. */
public final class DteRules {

    public static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");
    /** La única tasa que se certifica: exentas y tasa cero llevan otras frases y otro impuesto. */
    public static final BigDecimal IVA = new BigDecimal("12");
    private static final BigDecimal FACTOR_IVA = new BigDecimal("1.12");
    private static final int DECIMALES = 6;
    private static final int MAXIMO_DESCRIPCION = 500;
    private static final int MAXIMO_NOMBRE = 100;

    private static final Map<String, String> TEXTO_DE_FRASE = Map.of(
            "1-1", "Sujeto a pagos trimestrales ISR",
            "1-2", "Sujeto a retención definitiva ISR",
            "2-1", "Agente de Retención del IVA");

    private DteRules() {}

    /** Un renglón como quedó en la venta. {@code total}: ya con su descuento, sin el del documento. */
    public record Linea(boolean servicio, String descripcion, BigDecimal cantidad, @Nullable String unidad,
                        BigDecimal precio, @Nullable BigDecimal descuento, BigDecimal total) {}

    /**
     * Los renglones del DTE. La factura no tiene descuento del documento: lo que
     * falta entre la suma de los renglones y el total se reparte entre ellos.
     */
    public static List<Dte.Renglon> renglones(List<Linea> lineas, BigDecimal totalDelDocumento) {
        BigDecimal suma = lineas.stream().map(Linea::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal porRepartir = suma.subtract(totalDelDocumento);
        if (porRepartir.signum() < 0) {
            throw new IllegalStateException("Los renglones suman " + suma + " y el documento es de " + totalDelDocumento + ".");
        }
        List<Dte.Renglon> salida = new ArrayList<>();
        BigDecimal acumulado = BigDecimal.ZERO;
        BigDecimal repartido = BigDecimal.ZERO;
        for (Linea l : lineas) {
            // Sobre lo acumulado: así los centavos cuadran sin dejarle la diferencia al último.
            acumulado = acumulado.add(l.total());
            BigDecimal hasta = suma.signum() == 0 ? BigDecimal.ZERO
                    : porRepartir.multiply(acumulado).divide(suma, 2, RoundingMode.HALF_UP);
            BigDecimal parte = hasta.subtract(repartido);
            repartido = hasta;

            BigDecimal propio = l.descuento() == null ? BigDecimal.ZERO : l.descuento();
            BigDecimal bruto = l.total().add(propio);
            // 12.375 metros a Q 8.15 son 100.85625 y se cobró 100.86: el precio se ajusta para
            // que multiplicado dé lo cobrado.
            BigDecimal precio = l.precio().multiply(l.cantidad()).compareTo(bruto) == 0
                    ? l.precio() : bruto.divide(l.cantidad(), DECIMALES, RoundingMode.HALF_UP);
            salida.add(new Dte.Renglon(l.servicio(), recortar(l.descripcion(), MAXIMO_DESCRIPCION), l.cantidad(),
                    unidad(l.unidad()), precio, propio.add(parte), l.total().subtract(parte)));
        }
        return salida;
    }

    /** Lo que del total es base; el resto es IVA. */
    public static BigDecimal base(BigDecimal totalConIva) {
        return totalConIva.divide(FACTOR_IVA, DECIMALES, RoundingMode.HALF_UP);
    }

    /** La SAT guarda la unidad en tres letras: «Unidad» → UNI. */
    static String unidad(@Nullable String nombre) {
        String letras = nombre == null ? "" : Normalizer.normalize(nombre, Normalizer.Form.NFD)
                .replaceAll("[^A-Za-z]", "").toUpperCase(Locale.ROOT);
        return letras.isEmpty() ? "UNI" : letras.substring(0, Math.min(3, letras.length()));
    }

    /**
     * A quién se le factura. Lanza si trae un NIT que no existe: la SAT lo
     * rechazaría, y es mejor saberlo con el cliente enfrente.
     */
    public static Dte.Receptor receptor(@Nullable String nit, @Nullable String nombre) {
        String id = NitGuatemala.normalizar(nit);
        String quien = nombre == null || nombre.isBlank() ? null : recortar(nombre.trim(), MAXIMO_NOMBRE);
        if (id.isEmpty() || NitGuatemala.esConsumidorFinal(id)) {
            return new Dte.Receptor(NitGuatemala.CONSUMIDOR_FINAL, false, quien == null ? "CONSUMIDOR FINAL" : quien);
        }
        boolean dpi = NitGuatemala.esDpi(id);
        if (!dpi && !NitGuatemala.esValido(id)) {
            throw new IllegalStateException("El NIT " + nit.trim() + (quien == null ? "" : " de " + quien)
                    + " no es válido. Corrígelo, o deja CF para facturar a consumidor final.");
        }
        return new Dte.Receptor(id, dpi, quien == null ? id : quien);
    }

    public static List<Dte.Frase> frases(int escenarioIsr, boolean agenteRetenedorIva) {
        Dte.Frase isr = new Dte.Frase(1, escenarioIsr);
        return agenteRetenedorIva ? List.of(isr, new Dte.Frase(2, 1)) : List.of(isr);
    }

    /** Las frases como van impresas. */
    public static String textoDe(List<Dte.Frase> frases) {
        return frases.stream().map(f -> TEXTO_DE_FRASE.get(f.tipo() + "-" + f.escenario()))
                .filter(t -> t != null).collect(Collectors.joining(". "));
    }

    static String recortar(@Nullable String s, int max) {
        String v = s == null ? "" : s.trim().replaceAll("\\s+", " ");
        return v.length() <= max ? v : v.substring(0, max);
    }
}
