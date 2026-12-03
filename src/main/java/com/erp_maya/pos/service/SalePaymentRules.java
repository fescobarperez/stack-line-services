package com.erp_maya.pos.service;

import com.erp_maya.pos.dto.SaleDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pago dividido (fase 2c): validar las formas de pago de una venta y repartir
 * su monto por medio, para el turno de caja y la partida. Sin base de datos.
 */
public final class SalePaymentRules {

    private SalePaymentRules() {}

    public static final String EFECTIVO = "efectivo";
    public static final String TARJETA = "tarjeta";
    public static final String TRANSFERENCIA = "transferencia";
    public static final String CHEQUE = "cheque";
    public static final String MIXTO = "mixto";
    /** Los medios de un pago dividido, en el orden en que se muestran. */
    public static final List<String> MEDIOS = List.of(EFECTIVO, TARJETA, TRANSFERENCIA, CHEQUE);
    static final int MAX_PAGOS = 6;

    /** Un pago ya validado. */
    public record Pago(String method, BigDecimal amount, @Nullable String reference) {}

    /**
     * Valida las formas de pago contra el total: medio conocido, monto positivo
     * con centavos, y que sumen exactamente el total (el vuelto no es un pago).
     */
    public static List<Pago> validar(List<SaleDtos.PaymentRequest> pagos, BigDecimal total) {
        if (pagos == null || pagos.isEmpty()) throw new IllegalStateException("Indica al menos una forma de pago.");
        if (pagos.size() > MAX_PAGOS) throw new IllegalStateException("Hasta " + MAX_PAGOS + " formas de pago por venta.");
        List<Pago> out = new ArrayList<>();
        BigDecimal suma = BigDecimal.ZERO;
        for (SaleDtos.PaymentRequest p : pagos) {
            String medio = p.method() == null ? "" : p.method().trim().toLowerCase(Locale.ROOT);
            if (!MEDIOS.contains(medio)) throw new IllegalStateException("Forma de pago no reconocida: " + p.method());
            BigDecimal monto = p.amount();
            if (monto == null || monto.signum() <= 0) throw new IllegalStateException("Cada forma de pago debe tener un monto mayor que cero.");
            if (monto.stripTrailingZeros().scale() > 2) throw new IllegalStateException("Los montos van con centavos, sin más decimales.");
            monto = monto.setScale(2, RoundingMode.HALF_UP);
            String ref = p.reference() == null || p.reference().isBlank() ? null : p.reference().trim();
            out.add(new Pago(medio, monto, ref));
            suma = suma.add(monto);
        }
        BigDecimal esperado = total.setScale(2, RoundingMode.HALF_UP);
        if (suma.compareTo(esperado) != 0) {
            throw new IllegalStateException("Las formas de pago suman Q " + suma.toPlainString() + " y la venta es de Q "
                    + esperado.toPlainString() + ". Deben sumar lo mismo (el vuelto no es un pago).");
        }
        return out;
    }

    /** Lo que va en sales.payment_method: el medio si es uno solo, «mixto» si son varios. */
    public static String resumen(List<Pago> pagos) {
        Set<String> medios = new java.util.LinkedHashSet<>();
        pagos.forEach(p -> medios.add(p.method()));
        return medios.size() == 1 ? medios.iterator().next() : MIXTO;
    }

    /** Monto por medio de los pagos (todos los medios, en cero los que no se usaron). */
    public static Map<String, BigDecimal> porMedio(List<Pago> pagos) {
        Map<String, BigDecimal> m = vacio();
        for (Pago p : pagos) m.merge(p.method(), p.amount(), BigDecimal::add);
        return m;
    }

    /**
     * Monto por medio de una venta de una sola forma de pago, con la misma
     * lectura de siempre: «efectivo», algo con «tarjeta», «transfer» o «cheque».
     * Un medio que no se reconoce no cae en ninguno (cuenta solo en el total).
     */
    public static Map<String, BigDecimal> porMedio(@Nullable String metodo, BigDecimal total) {
        Map<String, BigDecimal> m = vacio();
        String s = metodo == null ? "" : metodo.trim().toLowerCase(Locale.ROOT);
        String medio = s.equals(EFECTIVO) ? EFECTIVO : s.contains(TARJETA) ? TARJETA
                : s.contains("transfer") ? TRANSFERENCIA : s.contains(CHEQUE) ? CHEQUE : null;
        if (medio != null) m.put(medio, total);
        return m;
    }

    private static Map<String, BigDecimal> vacio() {
        Map<String, BigDecimal> m = new LinkedHashMap<>();
        MEDIOS.forEach(k -> m.put(k, BigDecimal.ZERO));
        return m;
    }
}
