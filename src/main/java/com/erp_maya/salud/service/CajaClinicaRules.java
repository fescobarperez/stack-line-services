package com.erp_maya.salud.service;

import com.erp_maya.salud.dto.CajaClinicaDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reglas puras de la Caja de la clínica, sin base de datos (se prueban solas). */
final class CajaClinicaRules {

    private CajaClinicaRules() {}

    static final int MAX_CONCEPTO = 200;

    /** La lista de insumos permite facturar: cerrada, o la empresa no lo exige. */
    static boolean listo(@Nullable String suppliesStatus, boolean requiereCerrada) {
        return !requiereCerrada || (suppliesStatus != null && !SaludSuppliesService.PENDIENTE.equals(suppliesStatus));
    }

    /** El concepto de un renglón de la factura; con varios pacientes lleva el nombre. */
    static String concepto(String base, @Nullable String paciente, boolean variosPacientes) {
        String s = variosPacientes && paciente != null && !paciente.isBlank() ? base + " · " + paciente : base;
        return s.length() > MAX_CONCEPTO ? s.substring(0, MAX_CONCEPTO) : s;
    }

    /**
     * A quién se factura si no se elige: el primer responsable de pago cuando
     * la empresa lo prefiere y lo hay; si no, el primer paciente.
     */
    static CajaClinicaDtos.BillTo porDefecto(List<CajaClinicaDtos.BillTo> opciones, String preferencia) {
        if (SaludSettingsService.RESPONSABLE.equals(preferencia)) {
            for (CajaClinicaDtos.BillTo b : opciones) {
                if ("responsable".equals(b.kind())) return b;
            }
        }
        for (CajaClinicaDtos.BillTo b : opciones) {
            if ("paciente".equals(b.kind())) return b;
        }
        return opciones.isEmpty() ? cf() : opciones.get(0);
    }

    static CajaClinicaDtos.BillTo cf() {
        return new CajaClinicaDtos.BillTo(null, "Consumidor final", "CF", "cf");
    }

    /** Cambiar el precio de lista o descontar pide `salud_billing|editar`. */
    static boolean cambiaPrecio(@Nullable BigDecimal pedido, @Nullable BigDecimal lista, @Nullable BigDecimal descuento) {
        boolean distinto = pedido != null && (lista == null || pedido.compareTo(lista) != 0);
        boolean descuenta = descuento != null && descuento.signum() > 0;
        return distinto || descuenta;
    }

    // ── Saldo a favor (fase 5, mejora 2) ─────────────────────────────────

    /** Origen del descuento de un renglón pagado con saldo a favor (sale_items.discount_source). */
    static final String ORIGEN_ANTICIPO = "anticipo";

    /**
     * Cuánto saldo a favor se puede aplicar a estas citas: de cada paciente,
     * lo que tenga, sin pasar lo que suman sus propias citas.
     */
    static BigDecimal aplicable(List<Long> pacientes, List<BigDecimal> totales, Map<Long, BigDecimal> saldos) {
        Map<Long, BigDecimal> deuda = new HashMap<>();
        for (int i = 0; i < pacientes.size(); i++) deuda.merge(pacientes.get(i), totales.get(i), BigDecimal::add);
        BigDecimal out = BigDecimal.ZERO;
        for (Map.Entry<Long, BigDecimal> e : deuda.entrySet()) {
            out = out.add(e.getValue().min(positivo(saldos.get(e.getKey()))));
        }
        return CajaRules.q(out);
    }

    /**
     * El saldo a favor aplicado a cada cita. El de cada paciente cubre solo
     * sus citas, en el orden en que vienen. Si se pide más de lo que se puede
     * aplicar, no se aplica nada y se dice cuánto hay.
     */
    static List<BigDecimal> repartirSaldo(BigDecimal pedido, List<Long> pacientes, List<BigDecimal> totales,
                                          Map<Long, BigDecimal> saldos) {
        BigDecimal resto = CajaRules.q(positivo(pedido));
        BigDecimal maximo = aplicable(pacientes, totales, saldos);
        if (resto.compareTo(maximo) > 0) {
            throw new IllegalStateException("El saldo a favor que se puede aplicar a estas citas es Q"
                    + maximo.toPlainString() + ".");
        }
        Map<Long, BigDecimal> queda = new HashMap<>();
        for (Long p : pacientes) queda.putIfAbsent(p, positivo(saldos.get(p)));
        List<BigDecimal> out = new ArrayList<>();
        for (int i = 0; i < pacientes.size(); i++) {
            BigDecimal toma = resto.min(queda.get(pacientes.get(i))).min(positivo(totales.get(i)));
            queda.merge(pacientes.get(i), toma.negate(), BigDecimal::add);
            resto = resto.subtract(toma);
            out.add(CajaRules.q(toma));
        }
        return out;
    }

    /**
     * Cómo se descuenta de la factura el saldo aplicado a una cita: renglón
     * por renglón, en orden (consulta, insumos, extras), hasta lo que falta
     * pagar de cada uno. Devuelve el descuento que se agrega a cada renglón;
     * si por redondeo no cabe un centavo, ese queda en la factura.
     */
    static List<BigDecimal> descontarSaldo(BigDecimal credito, List<BigDecimal> brutos, List<BigDecimal> descuentos) {
        BigDecimal resto = CajaRules.q(positivo(credito));
        List<BigDecimal> out = new ArrayList<>();
        for (int i = 0; i < brutos.size(); i++) {
            BigDecimal libre = brutos.get(i).subtract(positivo(descuentos.get(i))).setScale(2, RoundingMode.DOWN).max(BigDecimal.ZERO);
            BigDecimal toma = resto.min(libre);
            resto = resto.subtract(toma);
            out.add(CajaRules.q(toma));
        }
        return out;
    }

    private static BigDecimal positivo(@Nullable BigDecimal v) {
        return v == null || v.signum() < 0 ? BigDecimal.ZERO : v;
    }

    /** Agrega una opción sin repetir el mismo cliente. */
    static void agregar(List<CajaClinicaDtos.BillTo> opciones, CajaClinicaDtos.BillTo b) {
        if (opciones.stream().noneMatch(o -> Objects.equals(o.clientId(), b.clientId()))) opciones.add(b);
    }
}
