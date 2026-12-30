package com.erp_maya.fel.service;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * NIT guatemalteco: normalización y dígito verificador (módulo 11).
 *
 * El último carácter verifica a los anteriores: cada dígito se multiplica
 * por su posición contada desde la derecha empezando en 2, se suma, y el
 * verificador es (11 − suma mod 11) mod 11, donde 10 se escribe K.
 * Validarlo aquí evita gastar una consulta al certificador en un NIT mal
 * tecleado.
 */
public final class NitGuatemala {

    public static final String CONSUMIDOR_FINAL = "CF";

    private static final Pattern FORMA = Pattern.compile("^\\d{1,12}[\\dK]$");

    private NitGuatemala() {}

    /** Mayúsculas y sin espacios, guiones, puntos ni diagonales. «C/F» → «CF». */
    public static String normalizar(String nit) {
        if (nit == null) return "";
        return nit.trim().toUpperCase(Locale.ROOT).replaceAll("[\\s\\-./]", "");
    }

    public static boolean esConsumidorFinal(String nit) {
        return CONSUMIDOR_FINAL.equals(normalizar(nit));
    }

    /** Forma correcta y dígito verificador que cuadra. «CF» no es un NIT válido aquí. */
    public static boolean esValido(String nit) {
        String v = normalizar(nit);
        if (!FORMA.matcher(v).matches()) return false;
        return digitoVerificador(v.substring(0, v.length() - 1)) == v.charAt(v.length() - 1);
    }

    /** Un DPI (CUI) de 13 dígitos cuyo verificador cuadra. La SAT lo admite en lugar del NIT. */
    public static boolean esDpi(String valor) {
        String v = normalizar(valor);
        if (!v.matches("\\d{13}")) return false;
        int departamento = Integer.parseInt(v.substring(9, 11));
        int municipio = Integer.parseInt(v.substring(11, 13));
        if (departamento < 1 || departamento > 22 || municipio < 1) return false;
        int suma = 0;
        for (int i = 0; i < 8; i++) suma += Character.digit(v.charAt(i), 10) * (i + 2);
        return suma % 11 == Character.digit(v.charAt(8), 10);
    }

    static char digitoVerificador(String base) {
        int suma = 0;
        int peso = 2;
        for (int i = base.length() - 1; i >= 0; i--, peso++) {
            suma += Character.digit(base.charAt(i), 10) * peso;
        }
        int verificador = (11 - suma % 11) % 11;
        return verificador == 10 ? 'K' : Character.forDigit(verificador, 10);
    }

    /** El NIT a 12 caracteres con ceros a la izquierda, como lo pide Digifact en TAXID. */
    public static String rellenar12(String nit) {
        String v = normalizar(nit);
        if (v.length() > 12) throw new IllegalStateException("El NIT " + nit + " tiene más de 12 caracteres.");
        return "0".repeat(12 - v.length()) + v;
    }
}
