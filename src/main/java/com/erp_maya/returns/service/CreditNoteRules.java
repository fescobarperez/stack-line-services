package com.erp_maya.returns.service;

import com.erp_maya.catalog.service.SellStep;
import com.erp_maya.settings.service.TaxService;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Cuánto vale una nota de crédito. Lógica pura, sin base de datos.
 *
 * Los artículos se devuelven a lo que de verdad se cobró por ellos —con el
 * descuento de su renglón y la parte que le toca del descuento de la venta—,
 * nunca a un precio escrito a mano, y nunca más unidades de las que quedan ni
 * más dinero del que se facturó.
 */
public final class CreditNoteRules {

    /** Se devuelve todo lo que queda de la venta. */
    public static final String ANULACION = "anulacion";
    /** Se devuelven algunos artículos. */
    public static final String DEVOLUCION = "devolucion";
    /** Rebaja después de vender: no regresa ningún artículo. */
    public static final String DESCUENTO = "descuento";
    static final Set<String> TIPOS = Set.of(ANULACION, DEVOLUCION, DESCUENTO);

    private CreditNoteRules() {}

    /**
     * Un renglón vendido y cuánto ya se devolvió de él. `cantidad` y `devuelto` van en la
     * unidad en que se vendió; `existencia` y `regresado`, en la de la existencia: 2 quintales
     * son 200 libras.
     */
    public record Vendido(Long itemId, String nombre, @Nullable Long productId,
                          BigDecimal cantidad, BigDecimal importe, BigDecimal devuelto,
                          @Nullable String unidad, BigDecimal existencia, BigDecimal regresado) {

        /** Vendido en la unidad de la existencia. */
        public Vendido(Long itemId, String nombre, @Nullable Long productId, BigDecimal cantidad, BigDecimal importe,
                       BigDecimal devuelto) {
            this(itemId, nombre, productId, cantidad, importe, devuelto, null, cantidad, devuelto);
        }

        Vendido conDevuelto(BigDecimal mas) {
            return new Vendido(itemId, nombre, productId, cantidad, importe, devuelto.add(mas), unidad, existencia, regresado.add(mas));
        }

        public BigDecimal disponible() {
            return cantidad.subtract(devuelto).max(BigDecimal.ZERO);
        }
    }

    /** Lo que se pide devolver de un renglón. */
    public record Pedido(Long itemId, BigDecimal cantidad) {}

    /** Un renglón de la nota, ya con su importe y lo que vuelve a la existencia. */
    public record Renglon(Long itemId, BigDecimal cantidad, BigDecimal importe, BigDecimal existencia) {}

    /**
     * El resultado. `ajuste` es lo que se quita porque la venta ya tenía
     * descuentos posteriores: los artículos valían más de lo que queda por
     * acreditar.
     */
    public record Nota(List<Renglon> renglones, BigDecimal ajuste, BigDecimal total, BigDecimal iva) {}

    /**
     * Lo que se cobró de verdad por cada renglón: su importe menos la parte del
     * descuento general de la venta. Suma exactamente el total de la venta.
     */
    public static Map<Long, BigDecimal> netos(List<Vendido> vendidos, BigDecimal totalVenta) {
        BigDecimal suma = vendidos.stream().map(Vendido::importe).reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        BigDecimal acumulado = BigDecimal.ZERO;
        BigDecimal repartido = BigDecimal.ZERO;
        for (Vendido v : vendidos) {
            acumulado = acumulado.add(v.importe());
            BigDecimal hasta = suma.signum() == 0 ? BigDecimal.ZERO
                    : totalVenta.multiply(acumulado).divide(suma, 2, RoundingMode.HALF_UP);
            out.put(v.itemId(), hasta.subtract(repartido));
            repartido = hasta;
        }
        return out;
    }

    /**
     * El importe de devolver `cantidad` unidades más. Va por acumulados para
     * que devolver en varias notas sume, al centavo, lo que costó el renglón.
     */
    public static BigDecimal importe(BigDecimal neto, BigDecimal vendida, BigDecimal devuelta, BigDecimal cantidad) {
        if (vendida.signum() == 0) return BigDecimal.ZERO.setScale(2);
        BigDecimal antes = neto.multiply(devuelta).divide(vendida, 2, RoundingMode.HALF_UP);
        BigDecimal despues = neto.multiply(devuelta.add(cantidad)).divide(vendida, 2, RoundingMode.HALF_UP);
        return despues.subtract(antes);
    }

    /**
     * Lo que vuelve a la existencia al devolver `cantidad` más de ese renglón. Cuenta lo
     * que ya volvió, así la última devolución regresa justo lo que falte: 3 pulgadas de
     * 0.0254 metros sacaron 0.076 y, de una en una, regresan 0.025, 0.026 y 0.025.
     */
    static BigDecimal existencia(Vendido v, BigDecimal cantidad) {
        if (v.cantidad().signum() == 0) return BigDecimal.ZERO;
        BigDecimal hasta = v.existencia().multiply(v.devuelto().add(cantidad))
                .divide(v.cantidad(), SellStep.DECIMALES, RoundingMode.HALF_UP);
        return hasta.subtract(v.regresado()).max(BigDecimal.ZERO);
    }

    /**
     * Calcula la nota y valida lo que se pide.
     *
     * @param acreditado lo que ya se acreditó de esta venta en notas vigentes
     * @param tasa       la tasa de IVA con la que se vendió, no la de hoy
     */
    public static Nota calcular(String tipo, List<Vendido> vendidos, BigDecimal totalVenta, BigDecimal acreditado,
                                BigDecimal tasa, List<Pedido> pedidos, BigDecimal montoDescuento) {
        if (!TIPOS.contains(tipo)) {
            throw new IllegalStateException("Tipo de nota no reconocido: " + tipo + ". Usa anulacion, devolucion o descuento.");
        }
        BigDecimal queda = totalVenta.subtract(acreditado).setScale(2, RoundingMode.HALF_UP);
        if (queda.signum() <= 0) {
            throw new IllegalStateException("Esta venta ya está acreditada por completo; no queda nada por devolver.");
        }

        List<Renglon> renglones = new ArrayList<>();
        BigDecimal bruto;
        if (DESCUENTO.equals(tipo)) {
            if (montoDescuento == null || montoDescuento.signum() <= 0) {
                throw new IllegalStateException("Escribe el monto del descuento.");
            }
            if (montoDescuento.stripTrailingZeros().scale() > 2) {
                throw new IllegalStateException("El monto del descuento va con centavos, sin más decimales.");
            }
            bruto = montoDescuento.setScale(2, RoundingMode.HALF_UP);
            if (bruto.compareTo(queda) > 0) {
                throw new IllegalStateException("El descuento (Q " + bruto.toPlainString()
                        + ") supera lo que queda por acreditar de la venta: Q " + queda.toPlainString() + ".");
            }
        } else {
            List<Pedido> lista = ANULACION.equals(tipo)
                    ? vendidos.stream().filter(v -> v.disponible().signum() > 0)
                        .map(v -> new Pedido(v.itemId(), v.disponible())).toList()
                    : pedidos == null ? List.of() : pedidos;
            if (lista.isEmpty()) {
                throw new IllegalStateException(ANULACION.equals(tipo)
                        ? "Ya se devolvieron todos los artículos de esta venta."
                        : "Elige al menos un artículo para devolver.");
            }
            Map<Long, BigDecimal> netos = netos(vendidos, totalVenta);
            Set<Long> vistos = new HashSet<>();
            bruto = BigDecimal.ZERO;
            for (Pedido p : lista) {
                Vendido v = vendidos.stream().filter(x -> x.itemId().equals(p.itemId())).findFirst()
                        .orElseThrow(() -> new IllegalStateException("Uno de los artículos no es de esta venta."));
                if (!vistos.add(p.itemId())) {
                    throw new IllegalStateException(v.nombre() + " viene repetido; ponlo una sola vez con su cantidad.");
                }
                if (p.cantidad() == null || p.cantidad().signum() <= 0) {
                    throw new IllegalStateException("La cantidad a devolver de " + v.nombre() + " debe ser mayor que cero.");
                }
                if (p.cantidad().stripTrailingZeros().scale() > SellStep.DECIMALES) {
                    throw new IllegalStateException("La cantidad a devolver de " + v.nombre() + " admite hasta 3 decimales.");
                }
                if (p.cantidad().compareTo(v.disponible()) > 0) {
                    throw new IllegalStateException("De " + v.nombre() + " solo quedan " + plano(v.disponible())
                            + " por devolver y se piden " + plano(p.cantidad()) + ".");
                }
                BigDecimal importe = importe(netos.get(v.itemId()), v.cantidad(), v.devuelto(), p.cantidad());
                renglones.add(new Renglon(v.itemId(), p.cantidad(), importe, existencia(v, p.cantidad())));
                bruto = bruto.add(importe);
            }
        }

        // Con descuentos posteriores a la venta, los artículos valen más de lo
        // que queda por acreditar: la nota llega hasta ahí.
        BigDecimal ajuste = bruto.subtract(queda).max(BigDecimal.ZERO);
        BigDecimal total = bruto.subtract(ajuste);
        if (total.signum() <= 0) {
            throw new IllegalStateException("Lo que se devuelve no tiene valor: se vendió en Q 0.00.");
        }
        BigDecimal iva = total.multiply(TaxService.factorOverGross(tasa)).setScale(2, RoundingMode.HALF_UP);
        return new Nota(renglones, ajuste, total, iva);
    }

    /**
     * Reparte unidades ya devueltas que no dicen de qué renglón son (notas
     * anteriores a la 118): en orden, entre los renglones del mismo producto.
     */
    public static Map<Long, BigDecimal> repartirPorProducto(List<Vendido> vendidos, Map<Long, BigDecimal> porProducto) {
        Map<Long, BigDecimal> out = new LinkedHashMap<>();
        Map<Long, BigDecimal> resta = new LinkedHashMap<>(porProducto);
        for (Vendido v : vendidos) {
            BigDecimal falta = v.productId() == null ? null : resta.get(v.productId());
            if (falta == null || falta.signum() <= 0) continue;
            BigDecimal toma = falta.min(v.disponible());
            out.put(v.itemId(), toma);
            resta.put(v.productId(), falta.subtract(toma));
        }
        return out;
    }

    static String plano(BigDecimal v) {
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }
}
