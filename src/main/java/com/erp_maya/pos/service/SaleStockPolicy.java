package com.erp_maya.pos.service;

import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.pos.domain.Sale;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Vender más de lo que hay. La empresa elige en Configuración → Punto de venta: solo
 * avisar (como siempre: la existencia queda en negativo), pedir la autorización
 * `pos_no_stock`, o no dejar. La caja ya lo dice antes de cobrar, pero la existencia
 * pudo cambiar en otra caja: el que decide es esto, con los productos apartados.
 *
 * Los productos con lotes no pasan por aquí: sin existencia no se venden nunca
 * ({@link StockService#move}).
 */
@Singleton
public class SaleStockPolicy {

    static final String AUTORIZACION = "pos_no_stock";
    private static final BigDecimal CIEN = BigDecimal.valueOf(100);

    /** Todo en la unidad de la existencia. Una en negativo no suma a lo que falta: esas ya se vendieron. */
    record Falta(String producto, BigDecimal precio, BigDecimal pedido, BigDecimal hay) {

        Falta { hay = hay.max(BigDecimal.ZERO); }

        BigDecimal falta() { return pedido.subtract(hay); }

        String texto() {
            return producto + " (hay " + plano(hay) + " y se piden " + plano(pedido) + ")";
        }
    }

    private final PosOptions options;
    private final StockService stock;
    private final AuthorizationGate gate;

    public SaleStockPolicy(PosOptions options, StockService stock, AuthorizationGate gate) {
        this.options = options;
        this.stock = stock;
        this.gate = gate;
    }

    /** Se llama con los productos ya apartados y antes de moverlos. */
    public void revisar(Sale venta, @Nullable Long autorizacionId) {
        PosOptions.SinExistencia politica = options.sinExistencia();
        if (politica == PosOptions.SinExistencia.AVISAR) return;
        List<Falta> faltan = faltantes(venta);
        if (faltan.isEmpty()) return;

        String cuales = "No alcanza la existencia en " + venta.getBranch().getName() + " de "
                + faltan.stream().map(Falta::texto).collect(Collectors.joining(", ")) + ".";
        if (politica == PosOptions.SinExistencia.BLOQUEAR) throw new IllegalStateException(cuales);
        gate.exigir(new AuthorizationGate.Operacion(AUTORIZACION, monto(faltan), null, porcentaje(faltan),
                        venta.getBranch().getId(), null, null, venta.getDocNumber()),
                autorizacionId, nivel -> cuales + " Requiere autorización de " + nivel + ".");
    }

    private List<Falta> faltantes(Sale venta) {
        Map<Product, BigDecimal> pedido = venta.stockByProduct();
        pedido.keySet().removeIf(p -> !StockService.tracksStock(p) || p.usesLots());
        Map<Long, BigDecimal> hay = stock.sellable(pedido.keySet().stream().map(Product::getId).toList(), venta.getBranch().getId());
        List<Falta> faltan = new ArrayList<>();
        pedido.forEach((p, cantidad) -> {
            Falta f = new Falta(p.getName(), p.getPrice() == null ? BigDecimal.ZERO : p.getPrice(), cantidad,
                    hay.getOrDefault(p.getId(), BigDecimal.ZERO));
            if (f.falta().signum() > 0) faltan.add(f);
        });
        return faltan;
    }

    /** Lo que vale lo que no hay, al precio público. La caja lo calcula igual (lib/existencia.js). */
    static BigDecimal monto(List<Falta> faltan) {
        return valor(faltan, true).setScale(2, RoundingMode.HALF_UP);
    }

    /** Qué parte de lo pedido de esos productos no hay. */
    static BigDecimal porcentaje(List<Falta> faltan) {
        BigDecimal pedido = valor(faltan, false);
        return pedido.signum() == 0 ? CIEN : valor(faltan, true).multiply(CIEN).divide(pedido, 3, RoundingMode.HALF_UP);
    }

    private static BigDecimal valor(List<Falta> faltan, boolean soloLoQueFalta) {
        return faltan.stream().map(f -> f.precio().multiply(soloLoQueFalta ? f.falta() : f.pedido()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String plano(BigDecimal v) {
        return v.signum() == 0 ? "0" : v.stripTrailingZeros().toPlainString();
    }
}
