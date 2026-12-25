package com.erp_maya.loyalty.service;

import com.erp_maya.loyalty.dto.LoyaltyDtos.Bonus;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Program;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Tier;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.stream.Stream;

/** Las cuentas del programa de puntos, sin base de datos. */
final class LoyaltyRules {

    private LoyaltyRules() {}

    /**
     * El nivel según los puntos GANADOS, no el saldo: canjear no baja de nivel.
     * Los niveles vienen ordenados y el primero empieza en cero.
     */
    static Tier nivel(Program p, int ganados) {
        Tier actual = p.tiers().get(0);
        for (Tier t : p.tiers()) if (ganados >= t.minPoints()) actual = t;
        return actual;
    }

    /** El mayor de los bonos activos que cumple la compra; 1 si ninguno. */
    static BigDecimal bono(Program p, LocalDate hoy, @Nullable LocalDate nacimiento, boolean primeraDelMes) {
        boolean finDeSemana = hoy.getDayOfWeek() == DayOfWeek.SATURDAY || hoy.getDayOfWeek() == DayOfWeek.SUNDAY;
        return Stream.of(
                        si(p.bonuses().weekend(), finDeSemana),
                        si(p.bonuses().birthday(), cumple(nacimiento, hoy)),
                        si(p.bonuses().firstOfMonth(), primeraDelMes))
                .reduce(BigDecimal.ONE, BigDecimal::max);
    }

    private static BigDecimal si(Bonus b, boolean aplica) {
        return b.active() && aplica ? b.multiplier() : BigDecimal.ONE;
    }

    /** Los del 29 de febrero cumplen el 28 cuando el año no es bisiesto. */
    static boolean cumple(@Nullable LocalDate nacimiento, LocalDate hoy) {
        return nacimiento != null && MonthDay.from(nacimiento).atYear(hoy.getYear()).equals(hoy);
    }

    /** Puntos que da una compra: solo enteros, hacia abajo. */
    static int puntos(Program p, BigDecimal pagado, BigDecimal multiplicador) {
        if (pagado.signum() <= 0) return 0;
        return pagado.multiply(p.pointsPerQ10()).multiply(multiplicador)
                .divide(BigDecimal.TEN, 0, RoundingMode.DOWN).intValue();
    }

    /** Lo que se rebaja por esos puntos. */
    static BigDecimal valor(Program p, int puntos) {
        return p.pointValue().multiply(BigDecimal.valueOf(puntos)).setScale(2, RoundingMode.DOWN);
    }

    /**
     * Cuántos puntos de una venta deshace una nota de crédito: la parte que ya
     * está acreditada contando esta nota, menos los que deshicieron las
     * anteriores. Con toda la venta acreditada no queda ninguno por redondeo.
     *
     * @param puntos     los que dio (o canjeó) la venta
     * @param acreditado suma de sus notas vigentes, incluida esta
     */
    static int porDeshacer(int puntos, BigDecimal totalVenta, BigDecimal acreditado, int yaDeshechos) {
        if (puntos <= 0 || totalVenta.signum() <= 0) return 0;
        int hasta = acreditado.compareTo(totalVenta) >= 0 ? puntos
                : acreditado.multiply(BigDecimal.valueOf(puntos)).divide(totalVenta, 0, RoundingMode.DOWN).intValue();
        return Math.max(0, hasta - yaDeshechos);
    }
}
