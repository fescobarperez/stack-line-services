package com.erp_maya.marketing.service;

import com.erp_maya.catalog.domain.Category;
import com.erp_maya.catalog.repository.CategoryRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.marketing.domain.Promotion;
import com.erp_maya.marketing.dto.PromotionEngineDtos.ApplyRequest;
import com.erp_maya.marketing.dto.PromotionEngineDtos.CartItem;
import com.erp_maya.marketing.dto.PromotionEngineDtos.LineDiscount;
import com.erp_maya.marketing.repository.PromotionRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Una promoción solo se aplica en su sucursal y a lo que está en su categoría. */
class PromotionScopeTest {

    private static final List<Branch> SUCURSALES = List.of(sucursal(1, "Central"), sucursal(2, "Bodega Central"));

    @Test
    void laDeUnaSucursalSoloAplicaEnElla() {
        assertTrue(PromotionEngineService.matchesBranch("Central", 1L, SUCURSALES));
        assertFalse(PromotionEngineService.matchesBranch("Central", 2L, SUCURSALES));
        assertFalse(PromotionEngineService.matchesBranch("Central", null, SUCURSALES));
    }

    @Test
    void todasYLosNombresDeEjemploNoRestringen() {
        assertTrue(PromotionEngineService.matchesBranch("Todas", 2L, SUCURSALES));
        assertTrue(PromotionEngineService.matchesBranch(null, 2L, SUCURSALES));
        assertTrue(PromotionEngineService.matchesBranch("Zona 10", 2L, SUCURSALES));
    }

    @Test
    void elDescuentoDeUnaCategoriaAlcanzaASusSubcategorias() {
        assertEquals(new BigDecimal("10.00"), descuento("Cocinas", 1L));
        assertEquals(0, descuento("Jardines", 1L).signum());
        assertEquals(0, descuento("Cocinas", 2L).signum());
    }

    /** Con esto el ERP comprueba que un descuento «de promoción» lo sea, sin frenar al que se armó hace un rato. */
    @Test
    void elMaximoNoMiraElTipoDeClienteYPerdonaLaQueAcabaDeTerminar() {
        Promotion p = hogar();
        p.setClientType("Mayorista");
        p.setHoraInicio("10:00");
        p.setHoraFin("12:00");
        PromotionEngineService motor = motor(p);
        LocalDate hoy = LocalDate.of(2026, 12, 23);
        assertEquals(0, motor.apply(pedido("Hogar", 1L), hoy, LocalTime.of(11, 0)).totalDiscount().signum(), "a consumidor final no le toca");
        assertEquals(new BigDecimal("10.00"), motor.maximoPorRenglon(pedido("Hogar", 1L), hoy, LocalTime.of(11, 0)).get(0));
        assertEquals(new BigDecimal("10.00"), motor.maximoPorRenglon(pedido("Hogar", 1L), hoy, LocalTime.of(12, 40)).get(0));
        assertEquals(0, motor.maximoPorRenglon(pedido("Hogar", 1L), hoy, LocalTime.of(13, 30)).get(0).signum());
        assertEquals(0, motor.maximoPorRenglon(pedido("Hogar", 2L), hoy, LocalTime.of(11, 0)).get(0).signum(), "otra sucursal");
        p.setStatus("inactive");
        assertEquals(0, motor.maximoPorRenglon(pedido("Hogar", 1L), hoy, LocalTime.of(11, 0)).get(0).signum());
    }

    /** La pantalla guarda 0 = lunes … 6 = domingo. */
    @Test
    void seAplicaLosDiasQueSeEligieron() {
        LocalDate lunes = LocalDate.of(2026, 12, 21);
        for (int elegido = 0; elegido < 7; elegido++) {
            Promotion p = hogar();
            p.setDays(String.valueOf(elegido));
            for (int dia = 0; dia < 7; dia++) {
                BigDecimal rebaja = motor(p).apply(pedido("Hogar", 1L), lunes.plusDays(dia), LocalTime.NOON).totalDiscount();
                assertEquals(elegido == dia, rebaja.signum() > 0, "elegido " + elegido + ", hoy " + dia);
            }
        }
    }

    @Test
    void enUnNxMSeLlevanNYSePaganM() {
        assertEquals(new BigDecimal("10.00"), nxm(2, 1, 3), "2x1 con 3: se regala una");
        assertEquals(new BigDecimal("10.00"), nxm(3, 2, 3), "3x2 con 3: se regala una");
        assertEquals(new BigDecimal("10.00"), nxm(3, 2, 5));
        assertEquals(new BigDecimal("20.00"), nxm(3, 2, 6));
        assertEquals(new BigDecimal("20.00"), nxm(3, 1, 3), "3x1: se pagan una y se regalan dos");
        assertEquals(0, nxm(3, 2, 2).signum());
        assertEquals(0, nxm(2, 2, 4).signum(), "llevar lo mismo que se paga no es promoción");
        assertEquals(0, nxm(2, 0, 4).signum(), "nunca gratis del todo");
    }

    /** Lo que rebaja un NxM de cafés de Q10 a quien lleva esa cantidad. */
    private static BigDecimal nxm(int lleva, int paga, int cantidad) {
        Promotion p = promo("nxm", null);
        p.setProduct("Café");
        p.setNxmN(lleva);
        p.setNxmM(paga);
        return rebaja(p, item(1, "Café", "Bebidas", cantidad, 10));
    }

    @Test
    void elMontoFijoYElMinimoSoloRebajanDeSuCategoria() {
        CartItem mesa = item(1, "Mesa", "Hogar", 1, 60);
        CartItem pala = item(2, "Pala", "Jardines", 1, 140);
        for (String tipo : List.of("monto_fijo", "min_compra")) {
            Promotion p = promo(tipo, "50");
            p.setMinCompra(new BigDecimal("200"));
            assertEquals(List.of(new BigDecimal("15.00"), new BigDecimal("35.00")), renglones(p, mesa, pala), tipo + " en todo");
            p.setCategory("Hogar");
            assertEquals(List.of(new BigDecimal("50.00"), new BigDecimal("0.00")), renglones(p, mesa, pala), tipo + " en Hogar");
            p.setCategory("Bebidas");
            assertEquals(0, rebaja(p, mesa, pala).signum(), tipo + " sin nada de su categoría");
            p.setCategory(null);
            p.setProduct("pala ");
            assertEquals(List.of(new BigDecimal("0.00"), new BigDecimal("50.00")), renglones(p, mesa, pala), tipo + " en un producto");
        }
    }

    @Test
    void elPorcentajeDeUnProductoNoTocaALosDemas() {
        Promotion p = promo("pct_desc", "10");
        p.setProduct("Mesa");
        assertEquals(List.of(new BigDecimal("6.00"), new BigDecimal("0.00")),
                renglones(p, item(1, "Mesa", "Hogar", 1, 60), item(2, "Pala", "Jardines", 1, 140)));
    }

    @Test
    void unNxMSinProductoNiCategoriaNoRegalaNada() {
        Promotion p = promo("nxm", null);
        p.setNxmN(2);
        p.setNxmM(1);
        assertEquals(0, rebaja(p, item(1, "Mesa", "Hogar", 4, 60)).signum());
        p.setCategory("Hogar");
        assertEquals(new BigDecimal("120.00"), rebaja(p, item(1, "Mesa", "Hogar", 4, 60)));
    }

    @Test
    void elComboPideTodosSusProductosAunqueLlevenComasEnElNombre() {
        Promotion p = promo("combo", "10");
        p.setProduct("Tornillo 1/2, zinc, Mesa");
        CartItem tornillo = item(1, "Tornillo 1/2, zinc", "Ferretería", 1, 40);
        CartItem mesa = item(2, "Mesa", "Hogar", 1, 60);
        CartItem pala = item(3, "Pala", "Jardines", 1, 100);
        assertEquals(List.of(new BigDecimal("4.00"), new BigDecimal("6.00"), new BigDecimal("0.00")), renglones(p, tornillo, mesa, pala));
        assertEquals(0, rebaja(p, mesa, pala).signum(), "falta el tornillo");
        assertEquals(0, rebaja(p, item(4, "Tornillo", "Ferretería", 1, 40), mesa).signum(), "ese es otro tornillo");
    }

    /** 15 libras a Q 6.50 y 1 quintal (de 100) a Q 590: el mismo producto en dos renglones. */
    @Test
    void cadaUnidadEsSuRenglon() {
        CartItem libras = new CartItem(1L, "Clavo", "Fijación", BigDecimal.valueOf(15), new BigDecimal("6.50"), null);
        CartItem quintal = new CartItem(1L, "Clavo", "Fijación", BigDecimal.ONE, new BigDecimal("590"), 7L);
        assertEquals(List.of(new BigDecimal("9.75"), new BigDecimal("59.00")), renglones(promo("pct_desc", "10"), libras, quintal));
        assertEquals(List.of(new BigDecimal("14.18"), new BigDecimal("85.82")), renglones(promo("monto_fijo", "100"), libras, quintal));

        // Q 6 la libra no es el precio del quintal; un 3x2 en libras no regala quintales.
        Promotion especial = promo("precio_esp", "6");
        especial.setProduct("Clavo");
        assertEquals(List.of(new BigDecimal("7.50"), new BigDecimal("0.00")), renglones(especial, libras, quintal));
        Promotion tresPorDos = promo("nxm", null);
        tresPorDos.setProduct("Clavo");
        tresPorDos.setNxmN(3);
        tresPorDos.setNxmM(2);
        CartItem tresQuintales = new CartItem(1L, "Clavo", "Fijación", BigDecimal.valueOf(3), new BigDecimal("590"), 7L);
        assertEquals(List.of(new BigDecimal("32.50"), new BigDecimal("0.00")), renglones(tresPorDos, libras, tresQuintales));
    }

    private static Promotion promo(String tipo, String valor) {
        Promotion p = new Promotion();
        p.setId(9L);
        p.setName("Prueba");
        p.setPromoType(tipo);
        p.setValue(valor == null ? null : new BigDecimal(valor));
        return p;
    }

    private static CartItem item(long id, String nombre, String categoria, int cantidad, int precio) {
        return new CartItem(id, nombre, categoria, BigDecimal.valueOf(cantidad), BigDecimal.valueOf(precio), null);
    }

    private static List<BigDecimal> renglones(Promotion p, CartItem... items) {
        return motor(p).apply(new ApplyRequest(List.of(items), null, 1L), LocalDate.of(2026, 12, 23), LocalTime.NOON)
                .lines().stream().map(LineDiscount::discount).toList();
    }

    private static BigDecimal rebaja(Promotion p, CartItem... items) {
        return renglones(p, items).stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Lo que descuenta «10 % en Hogar, solo en Central» a un producto de Q100. */
    private static BigDecimal descuento(String categoria, long sucursal) {
        return motor(hogar()).apply(pedido(categoria, sucursal), LocalDate.of(2026, 12, 23), LocalTime.NOON)
                .lines().get(0).discount();
    }

    private static ApplyRequest pedido(String categoria, long sucursal) {
        return new ApplyRequest(List.of(new CartItem(1L, "Mesa", categoria, BigDecimal.ONE, new BigDecimal("100"), null)), null, sucursal);
    }

    private static Promotion hogar() {
        Promotion p = new Promotion();
        p.setId(9L);
        p.setName("Hogar 10 %");
        p.setStatus("active");
        p.setPromoType("pct_desc");
        p.setValue(new BigDecimal("10"));
        p.setCategory("Hogar");
        p.setBranches("Central");
        return p;
    }

    private static PromotionEngineService motor(Promotion p) {
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        return new PromotionEngineService(con(PromotionRepository.class, List.of(p)),
                con(BranchRepository.class, SUCURSALES),
                con(CategoryRepository.class, List.of(cat(3, "Hogar", null), cat(4, "Cocinas", 3L), cat(5, "Jardines", null))),
                tenant);
    }

    /** Un repositorio cuyas listas traen siempre lo mismo. */
    private static <T> T con(Class<T> tipo, List<?> filas) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (proxy, m, args) -> filas));
    }

    private static Branch sucursal(long id, String nombre) {
        Branch b = new Branch();
        b.setId(id);
        b.setName(nombre);
        return b;
    }

    private static Category cat(long id, String nombre, Long padre) {
        Category c = new Category();
        c.setId(id);
        c.setName(nombre);
        c.setParentId(padre);
        return c;
    }
}
