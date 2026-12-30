package com.erp_maya.pricing.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.service.ProductSaleUnits;
import com.erp_maya.catalog.service.SellStep;
import com.erp_maya.pricing.domain.PriceList;
import com.erp_maya.pricing.domain.ProductPrice;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Cuánto se cobra por un producto: el precio público, o el más bajo de los que le
 * tocan al cliente por su lista y por la cantidad que lleva. Sin base, para probarlo solo.
 */
public final class PriceRules {

    public static final String LISTA = "list";
    public static final String VOLUMEN = "volume";
    private static final BigDecimal CIEN = BigDecimal.valueOf(100);

    private PriceRules() {}

    /**
     * Desde esa cantidad se cobra ese precio.
     *
     * @param source de dónde sale: {@link #LISTA} o {@link #VOLUMEN}
     */
    public record Tier(BigDecimal min, BigDecimal price, String source) {}

    /** El precio público de un producto en una de sus unidades; sin unidad, en la suya. */
    public static BigDecimal publico(Product p, @Nullable ProductSaleUnit u) {
        if (u != null) return ProductSaleUnits.price(p, u);
        return p.getPrice() == null ? BigDecimal.ZERO : p.getPrice().setScale(2, RoundingMode.HALF_UP);
    }

    /**
     * Los precios bajo el público, del que pide menos cantidad al que pide más; cada
     * uno es más bajo que el anterior. Vacío = siempre el público.
     *
     * @param lista  la del cliente; nula = no tiene o no aplica
     * @param precios los del producto, de cualquier unidad y de cualquier lista
     */
    public static List<Tier> tiers(Product p, @Nullable ProductSaleUnit u, @Nullable PriceList lista, List<ProductPrice> precios) {
        BigDecimal publico = publico(p, u);
        List<Tier> todos = new ArrayList<>();
        Long unidad = u == null ? null : u.getId();
        precios.stream().filter(x -> Objects.equals(x.getSaleUnitId(), unidad) && leToca(x, lista))
                .forEach(x -> todos.add(new Tier(x.getMinQuantity(), x.getPrice(), origen(x))));
        // Un quintal sin precio propio vale 100 libras: también en su lista y por volumen.
        if (u != null && u.getPrice() == null) {
            boolean enSuLista = todos.stream().anyMatch(t -> LISTA.equals(t.source()));
            precios.stream().filter(x -> x.getSaleUnitId() == null && leToca(x, lista))
                    .filter(x -> x.getPriceListId() == null || !enSuLista)
                    .forEach(x -> todos.add(new Tier(
                            // Hacia arriba: con 100 libras de mínimo, 0.999 quintales todavía no llegan.
                            x.getMinQuantity().divide(u.getFactor(), SellStep.DECIMALES, RoundingMode.CEILING),
                            x.getPrice().multiply(u.getFactor()).setScale(2, RoundingMode.HALF_UP), origen(x))));
        }
        // El precio propio reemplaza al porcentaje: así un producto se deja fuera de la lista.
        boolean propio = todos.stream().anyMatch(t -> LISTA.equals(t.source()) && t.min().signum() == 0);
        if (lista != null && !propio && lista.getPercentOff().signum() > 0) {
            todos.add(new Tier(BigDecimal.ZERO, publico.multiply(CIEN.subtract(lista.getPercentOff()))
                    .divide(CIEN, 2, RoundingMode.HALF_UP), LISTA));
        }
        todos.sort(Comparator.comparing(Tier::min).thenComparing(Tier::price));
        List<Tier> out = new ArrayList<>();
        BigDecimal mejor = publico;
        for (Tier t : todos) {
            // Un centavo con 60 % menos redondea a cero: no se regala, se queda el que iba.
            if (t.price().signum() <= 0 || t.price().compareTo(mejor) >= 0) continue;
            out.add(t);
            mejor = t.price();
        }
        return List.copyOf(out);
    }

    /** El que se cobra al llevar esa cantidad. */
    public static BigDecimal price(BigDecimal publico, List<Tier> tiers, BigDecimal cantidad) {
        BigDecimal precio = publico;
        for (Tier t : tiers) {
            if (t.min().compareTo(cantidad) <= 0) precio = t.price();
        }
        return precio;
    }

    private static boolean leToca(ProductPrice x, @Nullable PriceList lista) {
        return x.getPriceListId() == null || lista != null && x.getPriceListId().equals(lista.getId());
    }

    private static String origen(ProductPrice x) {
        return x.getPriceListId() == null ? VOLUMEN : LISTA;
    }
}
