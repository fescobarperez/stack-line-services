package com.erp_maya.payable.service;

import com.erp_maya.payable.dto.PurchaseRegistrationDtos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Las cuentas del registro de una factura de compra, sin base de datos.
 *
 * Los precios se toman como vienen impresos. En Guatemala casi siempre
 * incluyen el IVA; si la factura los trae sin él, el total impreso lo delata
 * (renglones + impuestos = total) y se respeta.
 *
 * El costo con que entra cada renglón a bodega sale de su importe menos su
 * parte de los impuestos recuperables (el IVA, crédito fiscal), repartidos en
 * proporción al importe. Si la empresa no recupera el IVA (ajuste
 * `purchasing.cost_includes_tax`), el impuesto se queda en el costo.
 */
public final class PurchaseRegistrationRules {

    private PurchaseRegistrationRules() {
    }

    private static final BigDecimal CIEN = new BigDecimal("100");
    private static final Pattern DIAS = Pattern.compile("(\\d{1,3})");

    /** Importe del renglón: el impreso o cantidad × precio − descuento. */
    public static BigDecimal lineTotal(PurchaseRegistrationDtos.Line l) {
        if (l.lineTotal() != null) return money(l.lineTotal());
        BigDecimal precio = l.unitPrice() != null ? l.unitPrice() : BigDecimal.ZERO;
        BigDecimal bruto = nz(l.quantity()).multiply(precio);
        return money(bruto.subtract(nz(l.discount())));
    }

    /** Precio unitario a mostrar: el impreso o el importe entre la cantidad. */
    public static BigDecimal unitPrice(PurchaseRegistrationDtos.Line l, BigDecimal total) {
        if (l.unitPrice() != null) return l.unitPrice();
        if (l.quantity() == null || l.quantity().signum() == 0) return total;
        return total.divide(l.quantity(), 4, RoundingMode.HALF_UP);
    }

    /** Cuánto se tolera de diferencia por redondeo: un centavo por renglón, mínimo cinco. */
    public static BigDecimal tolerance(int renglones) {
        return new BigDecimal("0.01").multiply(BigDecimal.valueOf(renglones + 1L)).max(new BigDecimal("0.05"));
    }

    /**
     * ¿Los precios incluyen los impuestos? Lo que diga la petición; si no, lo
     * que cuadre con el total impreso; si nada cuadra, sí (lo usual aquí).
     */
    public static boolean pricesIncludeTax(Boolean pedido, BigDecimal renglones, BigDecimal impuestos,
                                           BigDecimal total, int cuantos) {
        if (pedido != null) return pedido;
        if (total == null || impuestos.signum() == 0) return true;
        BigDecimal tol = tolerance(cuantos);
        if (renglones.subtract(total).abs().compareTo(tol) <= 0) return true;
        return renglones.add(impuestos).subtract(total).abs().compareTo(tol) > 0;
    }

    /** El total que deberían dar los renglones según cómo vienen los precios. */
    public static BigDecimal expectedTotal(BigDecimal renglones, BigDecimal impuestos, boolean incluyen) {
        return incluyen ? renglones : renglones.add(impuestos);
    }

    /**
     * Costo por unidad de compra con que entra el renglón a bodega.
     *
     * @param importe        importe del renglón como viene impreso
     * @param renglones      suma de los importes de TODOS los renglones (para repartir)
     * @param recuperables   impuestos que se recuperan (IVA)
     * @param otros          impuestos que no se recuperan (IDP, timbre…)
     * @param incluyen       los precios impresos ya incluyen los impuestos
     * @param costoConImpuesto el IVA se queda en el costo (la empresa no lo recupera)
     */
    public static BigDecimal unitCost(BigDecimal importe, BigDecimal cantidad, BigDecimal renglones,
                                      BigDecimal recuperables, BigDecimal otros, boolean incluyen,
                                      boolean costoConImpuesto) {
        if (cantidad == null || cantidad.signum() <= 0) return BigDecimal.ZERO;
        BigDecimal parte = renglones.signum() == 0 ? BigDecimal.ZERO
                : importe.divide(renglones, 10, RoundingMode.HALF_UP);
        BigDecimal recuperable = recuperables.multiply(parte);
        BigDecimal noRecuperable = otros.multiply(parte);
        BigDecimal costo;
        if (incluyen) {
            // El importe ya trae todos los impuestos: se quita solo lo recuperable.
            costo = costoConImpuesto ? importe : importe.subtract(recuperable);
        } else {
            // Los impuestos vienen aparte: lo que no se recupera es costo.
            costo = importe.add(noRecuperable).add(costoConImpuesto ? recuperable : BigDecimal.ZERO);
        }
        return costo.divide(cantidad, 4, RoundingMode.HALF_UP);
    }

    /**
     * Diferencia entre el IVA impreso y el que corresponde a los renglones
     * gravados a la tasa de la empresa, o null si no vale la pena avisar. Un
     * renglón exento la explica: por eso solo es aviso.
     */
    public static BigDecimal ivaDifference(BigDecimal iva, BigDecimal renglones, BigDecimal tasa, boolean incluyen) {
        if (iva == null || tasa == null || tasa.signum() <= 0 || renglones.signum() <= 0) return null;
        BigDecimal esperado = incluyen
                ? renglones.multiply(tasa).divide(tasa.add(CIEN), 2, RoundingMode.HALF_UP)
                : renglones.multiply(tasa).divide(CIEN, 2, RoundingMode.HALF_UP);
        BigDecimal dif = iva.subtract(esperado).abs();
        BigDecimal margen = esperado.multiply(new BigDecimal("0.01")).max(new BigDecimal("0.10"));
        return dif.compareTo(margen) > 0 ? esperado : null;
    }

    /** Vencimiento: el de la factura; si no, la fecha más los días del plazo del proveedor («30 días»). */
    public static LocalDate dueDate(LocalDate pedido, LocalDate factura, String plazo) {
        if (pedido != null) return pedido;
        if (plazo != null) {
            String p = plazo.toLowerCase(Locale.ROOT);
            if (!p.contains("contado")) {
                Matcher m = DIAS.matcher(p);
                if (m.find()) return factura.plusDays(Long.parseLong(m.group(1)));
            }
        }
        return factura;
    }

    /** NIT comparable: sin guiones ni espacios, en mayúsculas. «CF» no identifica a nadie. */
    public static String nit(String nit) {
        if (nit == null) return null;
        String limpio = nit.replaceAll("[\\s.-]", "").toUpperCase(Locale.ROOT);
        return limpio.isEmpty() || limpio.equals("CF") || limpio.equals("C/F") ? null : limpio;
    }

    /** Códigos de impuesto que se recuperan, del ajuste («IVA» o «IVA,OTRO»). */
    public static Set<String> recoverableCodes(String ajuste) {
        if (ajuste == null || ajuste.isBlank()) return Set.of("IVA");
        List<String> codigos = new ArrayList<>();
        for (String c : ajuste.split(",")) {
            String t = c.trim().toUpperCase(Locale.ROOT);
            if (!t.isEmpty()) codigos.add(t);
        }
        return Set.copyOf(codigos);
    }

    /** Control de lote de un producto nuevo según lo que trae la factura. */
    public static String lotControlFor(String lote, LocalDate vence) {
        if (lote == null || lote.isBlank()) return "none";
        return vence != null ? "lot_expiry" : "lot";
    }

    public static BigDecimal money(BigDecimal v) {
        return nz(v).setScale(2, RoundingMode.HALF_UP);
    }

    public static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
