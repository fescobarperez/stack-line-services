package com.erp_maya.dashboard.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Cuentas para que un desglose de las ventas (por categoría, por margen) sume lo mismo que las ventas. */
public final class RepartoDeVentas {

    private RepartoDeVentas() {}

    /** Lo que suman las líneas de una venta en un grupo, junto al total de esa venta. */
    public record Parte<G>(Object venta, G grupo, BigDecimal lineas, BigDecimal totalVenta) {}

    /**
     * Ventas por grupo, de mayor a menor. El descuento general de una venta vive en su total, no en sus líneas,
     * así que se reparte entre ellas en proporción. Los centavos del redondeo van al grupo mayor.
     */
    public static <G> Map<G, BigDecimal> porGrupo(List<Parte<G>> partes) {
        Map<Object, BigDecimal> lineasDeLaVenta = new HashMap<>();
        for (Parte<G> p : partes) lineasDeLaVenta.merge(p.venta(), p.lineas(), BigDecimal::add);

        Map<G, BigDecimal> sumas = new HashMap<>();
        BigDecimal exacto = BigDecimal.ZERO;
        for (Parte<G> p : partes) {
            BigDecimal lineas = lineasDeLaVenta.get(p.venta());
            BigDecimal parte = lineas.signum() == 0 ? p.lineas()
                    : p.lineas().multiply(p.totalVenta()).divide(lineas, 8, RoundingMode.HALF_UP);
            sumas.merge(p.grupo(), parte, BigDecimal::add);
            exacto = exacto.add(parte);
        }

        List<Map.Entry<G, BigDecimal>> orden = new ArrayList<>(sumas.entrySet());
        orden.sort(Map.Entry.comparingByValue(Comparator.reverseOrder()));
        Map<G, BigDecimal> r = new LinkedHashMap<>();
        BigDecimal centavos = exacto.setScale(2, RoundingMode.HALF_UP);
        for (Map.Entry<G, BigDecimal> e : orden) {
            BigDecimal total = e.getValue().setScale(2, RoundingMode.HALF_UP);
            r.put(e.getKey(), total);
            centavos = centavos.subtract(total);
        }
        if (centavos.signum() != 0) r.merge(orden.get(0).getKey(), centavos, BigDecimal::add);
        return r;
    }
}
