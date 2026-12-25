package com.erp_maya.marketing.service;

import com.erp_maya.catalog.domain.Category;
import com.erp_maya.catalog.repository.CategoryRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.marketing.domain.Promotion;
import com.erp_maya.marketing.dto.PromotionEngineDtos.ApplyRequest;
import com.erp_maya.marketing.dto.PromotionEngineDtos.CartItem;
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
        assertEquals(new BigDecimal("10.00"), motor.maximoPorProducto(pedido("Hogar", 1L), hoy, LocalTime.of(11, 0)).get(1L));
        assertEquals(new BigDecimal("10.00"), motor.maximoPorProducto(pedido("Hogar", 1L), hoy, LocalTime.of(12, 40)).get(1L));
        assertEquals(0, motor.maximoPorProducto(pedido("Hogar", 1L), hoy, LocalTime.of(13, 30)).get(1L).signum());
        assertEquals(0, motor.maximoPorProducto(pedido("Hogar", 2L), hoy, LocalTime.of(11, 0)).get(1L).signum(), "otra sucursal");
        p.setStatus("inactive");
        assertEquals(0, motor.maximoPorProducto(pedido("Hogar", 1L), hoy, LocalTime.of(11, 0)).get(1L).signum());
    }

    /** Lo que descuenta «10 % en Hogar, solo en Central» a un producto de Q100. */
    private static BigDecimal descuento(String categoria, long sucursal) {
        return motor(hogar()).apply(pedido(categoria, sucursal), LocalDate.of(2026, 12, 23), LocalTime.NOON)
                .lines().get(0).discount();
    }

    private static ApplyRequest pedido(String categoria, long sucursal) {
        return new ApplyRequest(List.of(new CartItem(1L, "Mesa", categoria, BigDecimal.ONE, new BigDecimal("100"))), null, sucursal);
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
