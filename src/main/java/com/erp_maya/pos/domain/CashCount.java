package com.erp_maya.pos.domain;

import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

/**
 * Cuántos billetes o monedas de un valor se contaron al cerrar la caja.
 *
 * <p>Qué valores se cuentan lo dice la empresa (Configuración → Punto de venta); aquí se
 * guarda lo contado, así que cambiar esa lista no altera los cortes que ya se hicieron.
 *
 * @param kind {@link #BILLETE} o {@link #MONEDA}: de Q 1 hay de los dos
 */
@Serdeable
public record CashCount(String kind, BigDecimal value, int quantity) {

    public static final String BILLETE = "bill";
    public static final String MONEDA = "coin";

    public BigDecimal total() {
        return value.multiply(BigDecimal.valueOf(quantity));
    }

    /**
     * Lo que se guarda de un conteo: solo los valores de los que había algo.
     *
     * @param contado el efectivo con que se cierra; el conteo tiene que sumar eso
     * @return {@code null} si no se contó por denominación
     */
    public static List<CashCount> para(List<CashCount> conteo, BigDecimal contado) {
        if (conteo == null || conteo.isEmpty()) return null;
        for (CashCount c : conteo) {
            if (!BILLETE.equals(c.kind()) && !MONEDA.equals(c.kind()) || c.value() == null || c.value().signum() <= 0 || c.quantity() < 0) {
                throw new IllegalStateException("El conteo de efectivo trae un valor o una cantidad que no se puede contar");
            }
        }
        BigDecimal suma = conteo.stream().map(CashCount::total).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (suma.compareTo(contado) != 0) {
            throw new IllegalStateException("Los billetes y monedas suman Q " + suma.setScale(2, RoundingMode.HALF_UP)
                    + " y el efectivo contado dice Q " + contado.setScale(2, RoundingMode.HALF_UP) + ". Revisa el conteo.");
        }
        return conteo.stream().filter(c -> c.quantity() > 0).toList();
    }
}
