package com.erp_maya.reports.service;

import com.erp_maya.reports.dto.ReportsDtos.CategoryMargin;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** El margen por categoría de Reportería. */
class ReportsServiceTest {

    @Test
    void loQueNoTieneProductoSaleConSusVentasPeroSinCostoNiGanancia() {
        List<CategoryMargin> r = ReportsService.margenes(List.of(
                fila(1, null, null, "11200", null, "11200"),
                fila(2, 96L, "Hogar", "336", "180", "336")));

        assertEquals(List.of(new CategoryMargin(null, new BigDecimal("11200.00"), null, null, null),
                new CategoryMargin("Hogar", new BigDecimal("336.00"), new BigDecimal("180.00"),
                        new BigDecimal("156.00"), new BigDecimal("46.43"))), r);
    }

    @Test
    void unProductoSinCategoriaSiTieneCostoYNoSeMezclaConElTextoLibre() {
        List<CategoryMargin> r = ReportsService.margenes(List.of(
                fila(1, 6L, null, "100", "60", "100"), fila(1, null, null, "0", null, "100"),
                fila(2, null, null, "50", null, "50")));

        assertEquals(List.of(new CategoryMargin(null, new BigDecimal("100.00"), new BigDecimal("60.00"),
                new BigDecimal("40.00"), new BigDecimal("40.00")),
                new CategoryMargin(null, new BigDecimal("50.00"), null, null, null)), r);
    }

    @Test
    void elDescuentoGeneralBajaLaGananciaYUnaDevolucionRestaVentaYCosto() {
        List<CategoryMargin> r = ReportsService.margenes(List.of(
                fila(1, 96L, "Hogar", "400", "180", "360"),
                fila(2, 96L, "Hogar", "-100", "-45", "-100")));

        assertEquals(List.of(new CategoryMargin("Hogar", new BigDecimal("260.00"), new BigDecimal("135.00"),
                new BigDecimal("125.00"), new BigDecimal("48.08"))), r);
    }

    private static Object[] fila(long venta, Long producto, String categoria, String lineas, String costo, String total) {
        return new Object[]{venta, producto, categoria, new BigDecimal(lineas), costo == null ? null : new BigDecimal(costo),
                new BigDecimal(total)};
    }
}
