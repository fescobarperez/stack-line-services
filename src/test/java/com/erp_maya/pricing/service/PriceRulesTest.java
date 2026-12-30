package com.erp_maya.pricing.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.pricing.domain.PriceList;
import com.erp_maya.pricing.domain.ProductPrice;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** De los precios que le tocan al cliente se cobra el más bajo. */
class PriceRulesTest {

    private static final long MAYORISTA = 5L;
    private static final long QUINTAL = 7L;

    @Test
    void sinListaNiVolumenSeCobraElPublico() {
        assertEquals("", escalones(clavo("6.50"), null, null));
        assertEquals("6.50", precio("100", clavo("6.50"), null, null));
        assertEquals("0.00", precio("1", clavo(null), null, null));
    }

    @Test
    void elVolumenValeDesdeSuCantidadExacta() {
        ProductPrice[] v = {volumen("12", "5.90"), volumen("100", "5.25")};
        assertEquals("12→5.90 volume · 100→5.25 volume", escalones(clavo("6.50"), null, null, v));
        assertEquals("6.50", precio("11.999", clavo("6.50"), null, null, v));
        assertEquals("5.90", precio("12", clavo("6.50"), null, null, v));
        assertEquals("5.90", precio("99.999", clavo("6.50"), null, null, v));
        assertEquals("5.25", precio("100", clavo("6.50"), null, null, v));
    }

    @Test
    void laListaEsUnPorcentajeRedondeadoAlCentavo() {
        assertEquals("0→5.85 list", escalones(clavo("6.50"), null, lista("10")));
        assertEquals("0→5.72 list", escalones(clavo("6.50"), null, lista("12")));
        assertEquals("0→0.02 list", escalones(clavo("0.03"), null, lista("33.33")));
        assertEquals("", escalones(clavo("6.50"), null, lista("0")));
        assertEquals("", escalones(clavo("0.01"), null, lista("60")), "no baja a cero: se queda el público");
    }

    @Test
    void elPrecioPropioReemplazaAlPorcentajeAunqueSeaMasAlto() {
        assertEquals("0→5.00 list", escalones(clavo("6.50"), null, lista("10"), deLista("5.00")));
        assertEquals("0→6.20 list", escalones(clavo("6.50"), null, lista("10"), deLista("6.20")));
        assertEquals("", escalones(clavo("6.50"), null, lista("10"), deLista("6.50")), "igual al público: queda fuera de la lista");
        ProductPrice otra = new ProductPrice(1L, 1L, null, 99L, BigDecimal.ZERO, new BigDecimal("1.00"));
        assertEquals("0→5.85 list", escalones(clavo("6.50"), null, lista("10"), otra), "el precio de otra lista no le toca");
    }

    @Test
    void entreListaYVolumenGanaElMasBajo() {
        assertEquals("0→5.85 list · 100→5.25 volume",
                escalones(clavo("6.50"), null, lista("10"), volumen("12", "5.90"), volumen("100", "5.25")),
                "desde 12 no baja nada para quien ya paga 5.85");
        assertEquals("5.85", precio("50", clavo("6.50"), null, lista("10"), volumen("12", "5.90"), volumen("100", "5.25")));
        assertEquals("5.25", precio("100", clavo("6.50"), null, lista("10"), volumen("12", "5.90"), volumen("100", "5.25")));
    }

    /** El quintal sin precio propio son 100 libras: lo que baje la libra, lo baja él. */
    @Test
    void laUnidadSinPrecioPropioSigueAlProducto() {
        ProductSaleUnit quintal = quintal("100", null);
        assertEquals("650.00", precio("1", clavo("6.50"), quintal, null));
        assertEquals("1→525.00 volume", escalones(clavo("6.50"), quintal, null, volumen("100", "5.25")));
        assertEquals("0.12→590.00 volume · 1→525.00 volume",
                escalones(clavo("6.50"), quintal, null, volumen("12", "5.90"), volumen("100", "5.25")));
        assertEquals("0→500.00 list", escalones(clavo("6.50"), quintal, lista("10"), deLista("5.00")));
        assertEquals("0→585.00 list", escalones(clavo("6.50"), quintal, lista("10")));
        // 12 unidades en cajas de 7 son 1.714…: con 1.714 todavía no llega.
        assertEquals("1.715→41.30 volume", escalones(clavo("6.50"), quintal("7", null), null, volumen("12", "5.90")));
    }

    @Test
    void laUnidadConPrecioPropioLlevaLosSuyos() {
        ProductSaleUnit quintal = quintal("100", "590");
        assertEquals("", escalones(clavo("6.50"), quintal, null, volumen("12", "5.00")), "el volumen de la libra no toca el precio del quintal");
        assertEquals("0→531.00 list", escalones(clavo("6.50"), quintal, lista("10"), deLista("5.00")));
        ProductPrice suyo = new ProductPrice(1L, 1L, QUINTAL, null, new BigDecimal("5"), new BigDecimal("560"));
        assertEquals("5→560.00 volume", escalones(clavo("6.50"), quintal, null, suyo));
        assertEquals("", escalones(clavo("6.50"), null, null, suyo), "ni el del quintal toca la libra");
    }

    /** Aunque siga al producto, su propio precio de lista manda sobre el que le daría la libra. */
    @Test
    void elPropioDeLaUnidadMandaSobreElHeredado() {
        ProductPrice suyo = new ProductPrice(1L, 1L, QUINTAL, MAYORISTA, BigDecimal.ZERO, new BigDecimal("560"));
        assertEquals("0→560.00 list", escalones(clavo("6.50"), quintal("100", null), lista("10"), deLista("5.00"), suyo));
    }

    // ── Apoyo ──

    private static String escalones(Product p, ProductSaleUnit u, PriceList l, ProductPrice... precios) {
        return String.join(" · ", PriceRules.tiers(p, u, l, List.of(precios)).stream()
                .map(t -> t.min().stripTrailingZeros().toPlainString() + "→" + t.price().setScale(2) + " " + t.source()).toList());
    }

    private static String precio(String cantidad, Product p, ProductSaleUnit u, PriceList l, ProductPrice... precios) {
        return PriceRules.price(PriceRules.publico(p, u), PriceRules.tiers(p, u, l, Arrays.asList(precios)), new BigDecimal(cantidad))
                .setScale(2).toPlainString();
    }

    private static Product clavo(String precio) {
        Product p = new Product();
        p.setId(1L);
        p.setPrice(precio == null ? null : new BigDecimal(precio));
        return p;
    }

    private static ProductSaleUnit quintal(String trae, String precio) {
        ProductSaleUnit u = new ProductSaleUnit();
        u.setId(QUINTAL);
        u.setFactor(new BigDecimal(trae));
        u.setPrice(precio == null ? null : new BigDecimal(precio));
        return u;
    }

    private static PriceList lista(String menos) {
        PriceList l = new PriceList();
        l.setId(MAYORISTA);
        l.setPercentOff(new BigDecimal(menos));
        return l;
    }

    private static ProductPrice volumen(String desde, String precio) {
        return new ProductPrice(1L, 1L, null, null, new BigDecimal(desde), new BigDecimal(precio));
    }

    private static ProductPrice deLista(String precio) {
        return new ProductPrice(1L, 1L, null, MAYORISTA, BigDecimal.ZERO, new BigDecimal(precio));
    }
}
