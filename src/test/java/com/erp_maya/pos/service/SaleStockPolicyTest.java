package com.erp_maya.pos.service;

import com.erp_maya.pos.service.PosOptions.SinExistencia;
import com.erp_maya.pos.service.SaleStockPolicy.Falta;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Cuánto vale lo que no hay. Los casos son los mismos de existencia.test.js en maya-ui. */
class SaleStockPolicyTest {

    private static Falta falta(String precio, String pedido, String hay) {
        return new Falta("Taladro", new BigDecimal(precio), new BigDecimal(pedido), new BigDecimal(hay));
    }

    @Test
    void cuenta_solo_lo_que_falta() {
        List<Falta> uno = List.of(falta("350", "5", "2"));
        assertEquals("1050.00", SaleStockPolicy.monto(uno).toPlainString());
        assertEquals("60.000", SaleStockPolicy.porcentaje(uno).toPlainString());
        assertEquals("Taladro (hay 2 y se piden 5)", uno.get(0).texto());
    }

    @Test
    void varios_productos_se_suman_y_los_decimales_se_redondean_al_centavo() {
        List<Falta> dos = List.of(falta("350", "1", "0"), falta("3.33", "12.375", "10"));
        assertEquals("357.91", SaleStockPolicy.monto(dos).toPlainString());
        assertEquals("91.488", SaleStockPolicy.porcentaje(dos).toPlainString());
    }

    @Test
    void lo_que_ya_estaba_en_negativo_no_se_cobra_otra_vez() {
        List<Falta> uno = List.of(falta("10", "2", "-4"));
        assertEquals("20.00", SaleStockPolicy.monto(uno).toPlainString());
        assertEquals("100.000", SaleStockPolicy.porcentaje(uno).toPlainString());
    }

    @Test
    void sin_precio_falta_todo() {
        assertEquals("0.00", SaleStockPolicy.monto(List.of(falta("0", "2", "1"))).toPlainString());
        assertEquals("100", SaleStockPolicy.porcentaje(List.of(falta("0", "2", "1"))).toPlainString());
    }

    @Test
    void un_valor_desconocido_solo_avisa() {
        assertEquals(SinExistencia.AVISAR, SinExistencia.de(""));
        assertEquals(SinExistencia.AVISAR, SinExistencia.de("lo que sea"));
        assertEquals(SinExistencia.AUTORIZAR, SinExistencia.de(" autorizar "));
        assertEquals(SinExistencia.BLOQUEAR, SinExistencia.de("Bloquear"));
    }
}
