package com.erp_maya.salud.service;

import com.erp_maya.salud.domain.AppointmentSupply;
import com.erp_maya.salud.dto.SuppliesDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Reglas de los insumos de la cita: cantidad, precio, costo y de qué lote salió cada renglón. */
class SuppliesRulesTest {

    private static final BigDecimal MAX = new BigDecimal("99999");

    private static BigDecimal q(String v) {
        return new BigDecimal(v);
    }

    @Test
    void cantidadPositivaConTresDecimales() {
        assertEquals(q("2.500"), SuppliesRules.cantidad(q("2.5"), MAX));
        assertThrows(IllegalStateException.class, () -> SuppliesRules.cantidad(q("0"), MAX));
        assertThrows(IllegalStateException.class, () -> SuppliesRules.cantidad(q("-1"), MAX));
        assertThrows(IllegalStateException.class, () -> SuppliesRules.cantidad(null, MAX));
        assertThrows(IllegalStateException.class, () -> SuppliesRules.cantidad(q("1.0005"), MAX));
        assertThrows(IllegalStateException.class, () -> SuppliesRules.cantidad(q("100000"), MAX));
    }

    @Test
    void precioDeVentaOCero() {
        assertEquals(q("12.50"), SuppliesRules.precio(q("12.5")));
        assertEquals(q("0.00"), SuppliesRules.precio(null));
    }

    @Test
    void costoPromedioLuegoCostoLuegoCero() {
        assertEquals(q("3.2500"), SuppliesRules.costoUnitario(q("3.25"), q("4")));
        assertEquals(q("4.0000"), SuppliesRules.costoUnitario(q("0"), q("4")));
        assertEquals(q("0.0000"), SuppliesRules.costoUnitario(null, null));
    }

    @Test
    void laClaveNoConfundeBodegaNiLoteNulos() {
        assertEquals("1|2|0|0", SuppliesRules.clave(1L, 2L, null, null));
        assertEquals("1|2|7|9", SuppliesRules.clave(1L, 2L, 7L, 9L));
    }

    private static AppointmentSupply renglon(long id, String qty, Long lotId) {
        AppointmentSupply s = new AppointmentSupply();
        s.setId(id);
        s.setProductId(5L);
        s.setBranchId(1L);
        s.setLocationId(3L);
        s.setLotId(lotId);
        s.setQuantity(q(qty));
        return s;
    }

    private static Map<Long, SuppliesDtos.UsedLot> salio() {
        Map<Long, SuppliesDtos.UsedLot> m = new LinkedHashMap<>();
        m.put(10L, new SuppliesDtos.UsedLot(10L, "A", LocalDate.of(2027, 1, 1), q("3")));
        m.put(11L, new SuppliesDtos.UsedLot(11L, "B", LocalDate.of(2027, 6, 1), q("2")));
        return m;
    }

    @Test
    void elRenglonConLoteElegidoMuestraEseLote() {
        AppointmentSupply elegido = renglon(1, "2", 10L);
        AppointmentSupply auto = renglon(2, "3", null);
        List<SuppliesDtos.UsedLot> r = SuppliesRules.lotesDelRenglon(elegido, List.of(elegido, auto), salio());
        assertEquals(1, r.size());
        assertEquals("A", r.get(0).code());
        assertEquals(q("2"), r.get(0).quantity());
    }

    @Test
    void elAutomaticoMuestraLoQueQuedaDespuesDelElegido() {
        AppointmentSupply elegido = renglon(1, "2", 10L);
        AppointmentSupply auto = renglon(2, "3", null);
        List<SuppliesDtos.UsedLot> r = SuppliesRules.lotesDelRenglon(auto, List.of(elegido, auto), salio());
        assertEquals(2, r.size());
        assertEquals(q("1"), r.get(0).quantity());
        assertEquals("B", r.get(1).code());
        assertEquals(q("2"), r.get(1).quantity());
    }

    @Test
    void sinMovimientosNoHayLotes() {
        AppointmentSupply auto = renglon(2, "3", null);
        assertTrue(SuppliesRules.lotesDelRenglon(auto, List.of(auto), Map.of()).isEmpty());
    }

    @Test
    void laCitaDeUnaReferencia() {
        assertEquals(15L, SuppliesRules.citaDeRef("CITA-15"));
        assertEquals(null, SuppliesRules.citaDeRef("CITA-"));
        assertEquals(null, SuppliesRules.citaDeRef("CITA-1a"));
        assertEquals(null, SuppliesRules.citaDeRef("FAC-15"));
        assertEquals(null, SuppliesRules.citaDeRef(null));
    }
}
