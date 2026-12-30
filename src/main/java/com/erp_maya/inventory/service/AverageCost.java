package com.erp_maya.inventory.service;

import com.erp_maya.catalog.domain.Product;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** El costo de las existencias: promedio móvil ponderado. Lógica pura, para probarla sola. */
public final class AverageCost {

    private static final int DECIMALES = 4;

    private AverageCost() {}

    /** Lo que cuesta hoy una unidad: el promedio, o el costo de la ficha si todavía no ha entrado nada. Nulo si no hay ninguno. */
    public static BigDecimal of(Product p) {
        if (p.getAvgCost() != null && p.getAvgCost().signum() > 0) return p.getAvgCost();
        return p.getCost() != null && p.getCost().signum() > 0 ? p.getCost() : null;
    }

    /**
     * El promedio después de mover `qty` unidades (con signo) a un costo propio:
     * una compra, o algo que regresa —o vuelve a salir— al costo con que se movió.
     *
     * Antes una compra ponía el ÚLTIMO costo. Con eso, comprar 100 tornillos a
     * Q0.25 y después 100 a Q0.30 dejaba los 164 restantes valuados a Q0.30 y le
     * cargaba de más a cada proyecto que los consumiera.
     *
     * Sin existencia previa —o con existencia negativa por un descuadre— el
     * promedio es simplemente el costo de lo que entra: promediar contra una base
     * que no existe daría un número inventado.
     */
    static BigDecimal next(BigDecimal onHand, BigDecimal avg, BigDecimal qty, BigDecimal cost) {
        boolean sinBase = onHand.signum() <= 0 || avg == null || avg.signum() <= 0;
        if (sinBase) return qty.signum() > 0 ? cost.setScale(DECIMALES, RoundingMode.HALF_UP) : avg;
        BigDecimal queda = onHand.add(qty);
        BigDecimal valor = onHand.multiply(avg).add(qty.multiply(cost));
        // Una salida que deja la bodega en cero no cambia el promedio: es la
        // referencia para lo que se venda sin existencia hasta la próxima compra.
        if (queda.signum() <= 0 || valor.signum() <= 0) return avg;
        return valor.divide(queda, DECIMALES, RoundingMode.HALF_UP);
    }
}
