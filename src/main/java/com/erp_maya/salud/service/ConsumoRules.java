package com.erp_maya.salud.service;

import com.erp_maya.salud.dto.SuppliesDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * Kit de insumos por tipo de cita y reporte de consumo (fase 2d), sin base de
 * datos para probarlo solo.
 *
 * El reporte cuenta las citas con la lista de insumos cerrada (con renglones
 * o «sin insumos»): lo que costaron sus insumos (costo promedio guardado al
 * cerrar) y su valor de venta (el precio registrado, que es lo que se cobra).
 * El costo por cita incluye las que no usaron nada: es lo que cuesta en
 * insumos, en promedio, atender ese tipo de cita.
 */
final class ConsumoRules {

    private ConsumoRules() {}

    /** Una cita con la lista cerrada. */
    record Cita(Long id, Long typeId, String typeName, Long professionalId, String professionalName,
                boolean conInsumos) {}

    /** Un renglón de insumos de una cita cerrada. */
    record Renglon(Long appointmentId, Long productId, BigDecimal quantity, @Nullable BigDecimal unitCost,
                   BigDecimal unitPrice) {}

    record Producto(Long id, String sku, String name, @Nullable String unit) {}

    // ── Kit ──────────────────────────────────────────────────────────────

    /** El primer producto repetido en el kit, o nulo. */
    static @Nullable Long repetido(Collection<Long> productIds) {
        Set<Long> vistos = new HashSet<>();
        for (Long id : productIds) {
            if (!vistos.add(id)) return id;
        }
        return null;
    }

    /** Los productos del kit que no están en la lista, en el orden del kit. */
    static List<Long> faltanDelKit(List<Long> kit, Collection<Long> enLista) {
        Set<Long> ya = new HashSet<>(enLista);
        return kit.stream().filter(id -> !ya.contains(id)).distinct().toList();
    }

    // ── Reporte ──────────────────────────────────────────────────────────

    static SuppliesDtos.ConsumptionReport reporte(LocalDate from, LocalDate to, List<Cita> citas,
                                                  List<Renglon> renglones, Map<Long, Producto> productos,
                                                  int maxProductos) {
        Set<Long> ids = new HashSet<>();
        citas.forEach(c -> ids.add(c.id()));

        Map<Long, BigDecimal> costoCita = new HashMap<>();
        Map<Long, BigDecimal> ventaCita = new HashMap<>();
        Map<Long, Acumulado> porProducto = new LinkedHashMap<>();
        for (Renglon r : renglones) {
            if (!ids.contains(r.appointmentId())) continue;
            BigDecimal costo = costo(r);
            BigDecimal venta = venta(r);
            costoCita.merge(r.appointmentId(), costo, BigDecimal::add);
            ventaCita.merge(r.appointmentId(), venta, BigDecimal::add);
            Acumulado a = porProducto.computeIfAbsent(r.productId(), k -> new Acumulado());
            a.cantidad = a.cantidad.add(r.quantity());
            a.costo = a.costo.add(costo);
            a.venta = a.venta.add(venta);
            a.citas.add(r.appointmentId());
        }

        BigDecimal costo = suma(costoCita.values());
        BigDecimal venta = suma(ventaCita.values());
        int conInsumos = (int) citas.stream().filter(Cita::conInsumos).count();
        SuppliesDtos.ConsumptionTotals totales = new SuppliesDtos.ConsumptionTotals(citas.size(), conInsumos,
                dinero(costo), dinero(venta), promedio(costo, citas.size()));

        List<SuppliesDtos.ProductConsumption> productosFila = new ArrayList<>();
        porProducto.forEach((id, a) -> {
            Producto p = productos.get(id);
            productosFila.add(new SuppliesDtos.ProductConsumption(id, p == null ? "" : p.sku(),
                    p == null ? "Producto " + id : p.name(), p == null ? null : p.unit(),
                    a.cantidad, a.citas.size(), dinero(a.costo), dinero(a.venta)));
        });
        productosFila.sort(Comparator.comparing(SuppliesDtos.ProductConsumption::cost).reversed()
                .thenComparing(SuppliesDtos.ProductConsumption::quantity, Comparator.reverseOrder())
                .thenComparing(SuppliesDtos.ProductConsumption::name));

        return new SuppliesDtos.ConsumptionReport(from, to, totales,
                agrupar(citas, Cita::typeId, Cita::typeName, costoCita, ventaCita),
                agrupar(citas, Cita::professionalId, Cita::professionalName, costoCita, ventaCita),
                productosFila.size() > maxProductos ? List.copyOf(productosFila.subList(0, maxProductos)) : productosFila);
    }

    /** Por tipo de cita o por profesional; lo que más cuesta primero. */
    private static List<SuppliesDtos.ConsumptionRow> agrupar(List<Cita> citas, Function<Cita, Long> clave,
                                                            Function<Cita, String> nombre,
                                                            Map<Long, BigDecimal> costoCita,
                                                            Map<Long, BigDecimal> ventaCita) {
        Map<Long, String> nombres = new LinkedHashMap<>();
        Map<Long, int[]> cuentas = new HashMap<>(); // [citas, con insumos]
        Map<Long, BigDecimal> costos = new HashMap<>();
        Map<Long, BigDecimal> ventas = new HashMap<>();
        for (Cita c : citas) {
            Long k = clave.apply(c);
            nombres.putIfAbsent(k, nombre.apply(c));
            int[] n = cuentas.computeIfAbsent(k, x -> new int[2]);
            n[0]++;
            if (c.conInsumos()) n[1]++;
            costos.merge(k, costoCita.getOrDefault(c.id(), BigDecimal.ZERO), BigDecimal::add);
            ventas.merge(k, ventaCita.getOrDefault(c.id(), BigDecimal.ZERO), BigDecimal::add);
        }
        List<SuppliesDtos.ConsumptionRow> filas = new ArrayList<>();
        nombres.forEach((k, n) -> {
            int[] c = cuentas.get(k);
            filas.add(new SuppliesDtos.ConsumptionRow(k, n == null ? "" : n, c[0], c[1], dinero(costos.get(k)),
                    dinero(ventas.get(k)), promedio(costos.get(k), c[0])));
        });
        filas.sort(Comparator.comparing(SuppliesDtos.ConsumptionRow::cost).reversed()
                .thenComparing(SuppliesDtos.ConsumptionRow::appointments, Comparator.reverseOrder())
                .thenComparing(SuppliesDtos.ConsumptionRow::name));
        return filas;
    }

    private static final class Acumulado {
        BigDecimal cantidad = BigDecimal.ZERO;
        BigDecimal costo = BigDecimal.ZERO;
        BigDecimal venta = BigDecimal.ZERO;
        final Set<Long> citas = new HashSet<>();
    }

    static BigDecimal costo(Renglon r) {
        return r.unitCost() == null ? BigDecimal.ZERO : r.unitCost().multiply(r.quantity());
    }

    static BigDecimal venta(Renglon r) {
        return r.unitPrice().multiply(r.quantity()).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal suma(Collection<BigDecimal> xs) {
        return xs.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static BigDecimal dinero(BigDecimal x) {
        return x.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal promedio(BigDecimal total, int n) {
        return n == 0 ? BigDecimal.ZERO.setScale(2) : total.divide(BigDecimal.valueOf(n), 2, RoundingMode.HALF_UP);
    }
}
