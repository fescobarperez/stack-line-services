package com.erp_maya.inventory.service;

import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.Set;

/**
 * Sugerencia de compra (fase 3 de insumos clínicos), sin base de datos para
 * probarla sola.
 *
 * Cuánto pedir sale de los mínimos configurados por producto, sucursal y
 * ubicación: reponer hasta el punto de reorden o, si no tiene, hasta el
 * mínimo (lo mismo que quita la alerta). El consumo reciente no cambia la
 * cantidad: se informa junto con la cobertura en días para quien decide.
 */
final class ReorderRules {

    private ReorderRules() {}

    /**
     * Lo que cuenta como consumo: ventas, consumos de proyectos y de citas, y
     * sus reversas (anulación, devolución y reapertura de la cita). Traslados,
     * reacomodos y ajustes no son consumo.
     */
    static final Set<String> CONSUMO = Set.of("sale", "sale_void", "return", "return_void", "project_consumption",
            "project_return", "clinical_consumption", "clinical_return");

    static final int DIAS_POR_DEFECTO = 30;
    static final int DIAS_MAX = 365;

    static int dias(@Nullable Integer d) {
        if (d == null) return DIAS_POR_DEFECTO;
        return Math.max(1, Math.min(DIAS_MAX, d));
    }

    /** Hasta dónde reponer: el mayor entre el mínimo y el punto de reorden. */
    static BigDecimal objetivo(@Nullable BigDecimal minimo, @Nullable BigDecimal reorden) {
        BigDecimal m = minimo == null ? BigDecimal.ZERO : minimo;
        BigDecimal r = reorden == null ? BigDecimal.ZERO : reorden;
        return m.max(r);
    }

    static BigDecimal sugerido(BigDecimal hay, @Nullable BigDecimal minimo, @Nullable BigDecimal reorden) {
        return objetivo(minimo, reorden).subtract(hay).max(BigDecimal.ZERO);
    }

    /** Días que alcanza lo disponible al ritmo de consumo; nulo si no hubo consumo. */
    static @Nullable BigDecimal cobertura(BigDecimal hay, BigDecimal consumo, int dias) {
        if (consumo.signum() <= 0) return null;
        BigDecimal porDia = consumo.divide(BigDecimal.valueOf(dias), 6, RoundingMode.HALF_UP);
        return hay.max(BigDecimal.ZERO).divide(porDia, 1, RoundingMode.HALF_UP);
    }

    /**
     * Si un movimiento cuenta para el mínimo de un lugar: en un consultorio,
     * solo lo de ahí; en la bodega, toda la sucursal (la bodega la abastece);
     * sin sucursal (mínimo general), todo.
     */
    static boolean enAlcance(@Nullable Long branchId, @Nullable Long locationId, Long movBranchId,
                             @Nullable Long movLocationId) {
        if (branchId == null) return true;
        if (!branchId.equals(movBranchId)) return false;
        return locationId == null || Objects.equals(locationId, movLocationId);
    }
}
