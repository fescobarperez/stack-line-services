package com.erp_maya.payable;

import com.erp_maya.payable.dto.PurchaseRegistrationDtos;
import com.erp_maya.payable.service.PurchaseRegistrationRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PurchaseRegistrationRulesTest {

    private static BigDecimal d(String v) {
        return new BigDecimal(v);
    }

    private static PurchaseRegistrationDtos.Line linea(String cantidad, String precio, String descuento, String importe) {
        return new PurchaseRegistrationDtos.Line(1L, null, null, "x", null, d(cantidad),
                precio == null ? null : d(precio), descuento == null ? null : d(descuento),
                importe == null ? null : d(importe), null, null);
    }

    @Test
    void importeImpresoGanaSobreCantidadPorPrecio() {
        assertEquals(d("100.00"), PurchaseRegistrationRules.lineTotal(linea("3", "40", null, "100")));
        assertEquals(d("110.00"), PurchaseRegistrationRules.lineTotal(linea("3", "40", "10", null)));
    }

    @Test
    void precioUnitarioSaleDelImporteSiNoVieneImpreso() {
        var l = linea("4", null, null, "50");
        assertEquals(d("12.5000"), PurchaseRegistrationRules.unitPrice(l, d("50")));
    }

    @Test
    void preciosConIvaSiLosRenglonesDanElTotal() {
        assertTrue(PurchaseRegistrationRules.pricesIncludeTax(null, d("112.00"), d("12.00"), d("112.00"), 2));
    }

    @Test
    void preciosSinIvaSiRenglonesMasImpuestosDanElTotal() {
        assertFalse(PurchaseRegistrationRules.pricesIncludeTax(null, d("100.00"), d("12.00"), d("112.00"), 2));
    }

    @Test
    void loPedidoExplicitamenteGana() {
        assertFalse(PurchaseRegistrationRules.pricesIncludeTax(false, d("112.00"), d("12.00"), d("112.00"), 2));
    }

    @Test
    void costoSinIvaCuandoLosPreciosLoIncluyen() {
        // 2 renglones: 56 y 56 = 112 con IVA 12 → cada uno lleva 6 de IVA.
        BigDecimal costo = PurchaseRegistrationRules.unitCost(d("56.00"), d("2"), d("112.00"), d("12.00"),
                BigDecimal.ZERO, true, false);
        assertEquals(d("25.0000"), costo);
    }

    @Test
    void costoConIvaSiLaEmpresaNoLoRecupera() {
        BigDecimal costo = PurchaseRegistrationRules.unitCost(d("56.00"), d("2"), d("112.00"), d("12.00"),
                BigDecimal.ZERO, true, true);
        assertEquals(d("28.0000"), costo);
    }

    @Test
    void impuestosAparteQueNoSeRecuperanSonCosto() {
        // Precios sin impuestos: 100 + IVA 12 + IDP 5. El IDP entra al costo; el IVA no.
        BigDecimal costo = PurchaseRegistrationRules.unitCost(d("100.00"), d("10"), d("100.00"), d("12.00"),
                d("5.00"), false, false);
        assertEquals(d("10.5000"), costo);
    }

    @Test
    void avisaSiElIvaNoEsElDeLaTasa() {
        assertNull(PurchaseRegistrationRules.ivaDifference(d("12.00"), d("112.00"), d("12"), true));
        assertNotNull(PurchaseRegistrationRules.ivaDifference(d("5.00"), d("112.00"), d("12"), true));
        assertNull(PurchaseRegistrationRules.ivaDifference(d("12.00"), d("100.00"), d("12"), false));
    }

    @Test
    void vencimientoSegunElPlazoDelProveedor() {
        LocalDate f = LocalDate.of(2026, 12, 1);
        assertEquals(LocalDate.of(2026, 12, 31), PurchaseRegistrationRules.dueDate(null, f, "30 días"));
        assertEquals(f, PurchaseRegistrationRules.dueDate(null, f, "Contado"));
        assertEquals(f, PurchaseRegistrationRules.dueDate(null, f, null));
        assertEquals(LocalDate.of(2026, 12, 5), PurchaseRegistrationRules.dueDate(LocalDate.of(2026, 12, 5), f, "30 días"));
    }

    @Test
    void nitComparableIgnoraGuionesYConsumidorFinal() {
        assertEquals("12345678", PurchaseRegistrationRules.nit("1234567-8"));
        assertEquals("1234567K", PurchaseRegistrationRules.nit(" 123456-7k "));
        assertNull(PurchaseRegistrationRules.nit("CF"));
        assertNull(PurchaseRegistrationRules.nit(null));
    }

    @Test
    void impuestosRecuperablesDelAjuste() {
        assertEquals(Set.of("IVA"), PurchaseRegistrationRules.recoverableCodes(null));
        assertEquals(Set.of("IVA", "OTRO"), PurchaseRegistrationRules.recoverableCodes("iva, otro"));
    }

    @Test
    void productoNuevoConLoteSiLaFacturaLoTrae() {
        assertEquals("none", PurchaseRegistrationRules.lotControlFor(null, null));
        assertEquals("lot", PurchaseRegistrationRules.lotControlFor("L-1", null));
        assertEquals("lot_expiry", PurchaseRegistrationRules.lotControlFor("L-1", LocalDate.of(2027, 1, 1)));
    }

    @Test
    void toleranciaCreceConLosRenglones() {
        assertEquals(d("0.05"), PurchaseRegistrationRules.tolerance(1));
        assertEquals(d("0.11"), PurchaseRegistrationRules.tolerance(10));
    }
}
