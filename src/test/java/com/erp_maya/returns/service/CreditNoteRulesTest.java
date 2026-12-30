package com.erp_maya.returns.service;

import com.erp_maya.returns.service.CreditNoteRules.Nota;
import com.erp_maya.returns.service.CreditNoteRules.Pedido;
import com.erp_maya.returns.service.CreditNoteRules.Vendido;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.erp_maya.returns.service.CreditNoteRules.ANULACION;
import static com.erp_maya.returns.service.CreditNoteRules.DESCUENTO;
import static com.erp_maya.returns.service.CreditNoteRules.DEVOLUCION;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Que una nota valga lo que se cobró: ni más unidades, ni otro precio, ni más dinero. */
class CreditNoteRulesTest {

    private static final BigDecimal IVA = n("12");

    @Test
    void seDevuelveAlPrecioVendidoConSuIva() {
        Nota nota = CreditNoteRules.calcular(DEVOLUCION, List.of(vendido(1, "2", "672", "0")), n("672"), n("0"), IVA,
                List.of(new Pedido(1L, n("1"))), null);
        igual("336", nota.total());
        igual("36", nota.iva());
        igual("0", nota.ajuste());
    }

    @Test
    void elDescuentoDeLaVentaSeReparteEntreLosRenglones() {
        // 300 en renglones, Q30 de descuento general: se cobraron 270.
        List<Vendido> v = List.of(vendido(1, "1", "100", "0"), vendido(2, "2", "200", "0"));
        Map<Long, BigDecimal> netos = CreditNoteRules.netos(v, n("270"));
        igual("90", netos.get(1L));
        igual("180", netos.get(2L));
        igual("90", CreditNoteRules.calcular(DEVOLUCION, v, n("270"), n("0"), IVA,
                List.of(new Pedido(2L, n("1"))), null).total());
    }

    @Test
    void devolverEnVariasNotasSumaLoMismoAlCentavo() {
        // 3 unidades por 100.00: 33.33 + 33.34 + 33.33.
        BigDecimal suma = n("0");
        for (String ya : List.of("0", "1", "2")) {
            suma = suma.add(CreditNoteRules.importe(n("100"), n("3"), n(ya), n("1")));
        }
        igual("100", suma);

        List<Vendido> tres = List.of(vendido(1, "1", "0.10", "0"), vendido(2, "1", "0.10", "0"), vendido(3, "1", "0.10", "0"));
        igual("0.20", CreditNoteRules.netos(tres, n("0.20")).values().stream().reduce(BigDecimal.ZERO, BigDecimal::add));
    }

    @Test
    void noSeDevuelvenMasUnidadesDeLasQueQuedan() {
        List<Vendido> v = List.of(vendido(1, "2", "1100", "1"));
        String e = falla(DEVOLUCION, v, "1100", "550", List.of(new Pedido(1L, n("7"))), null);
        assertTrue(e.contains("solo quedan 1"), e);
        falla(DEVOLUCION, v, "1100", "550", List.of(new Pedido(1L, n("0"))), null);
        falla(DEVOLUCION, v, "1100", "550", List.of(new Pedido(1L, n("-1"))), null);
        falla(DEVOLUCION, v, "1100", "550", List.of(new Pedido(99L, n("1"))), null);
        falla(DEVOLUCION, v, "1100", "550", List.of(), null);
        List<Vendido> cuatro = List.of(vendido(1, "4", "400", "0"));
        falla(DEVOLUCION, cuatro, "400", "0", List.of(new Pedido(1L, n("3")), new Pedido(1L, n("3"))), null);
    }

    @Test
    void laAnulacionTotalAcreditaLoQueQueda() {
        List<Vendido> v = List.of(vendido(1, "2", "672", "1"), vendido(2, "1", "100", "0"));
        Nota nota = CreditNoteRules.calcular(ANULACION, v, n("772"), n("336"), IVA, null, null);
        assertEquals(2, nota.renglones().size());
        igual("436", nota.total());

        List<Vendido> todo = List.of(vendido(1, "2", "672", "2"));
        assertTrue(falla(ANULACION, todo, "672", "672", null, null).contains("por completo"));
        assertTrue(falla(ANULACION, todo, "672", "600", null, null).contains("todos los artículos"));
    }

    @Test
    void elDescuentoPosteriorNoPasaDeLoQueQueda() {
        List<Vendido> v = List.of(vendido(1, "1", "1000", "0"));
        Nota d = CreditNoteRules.calcular(DESCUENTO, v, n("1000"), n("0"), IVA, null, n("112"));
        igual("112", d.total());
        igual("12", d.iva());
        assertTrue(d.renglones().isEmpty());
        assertTrue(falla(DESCUENTO, v, "1000", "950", null, n("50.01")).contains("Q 50.00"));
        falla(DESCUENTO, v, "1000", "0", null, null);
        falla(DESCUENTO, v, "1000", "0", null, n("0"));
        falla(DESCUENTO, v, "1000", "0", null, n("1.005"));
    }

    @Test
    void siYaHuboUnDescuentoLaDevolucionLlegaHastaLoQueQueda() {
        Nota nota = CreditNoteRules.calcular(DEVOLUCION, List.of(vendido(1, "1", "1000", "0")), n("1000"), n("100"), IVA,
                List.of(new Pedido(1L, n("1"))), null);
        igual("1000", nota.renglones().get(0).importe());
        igual("100", nota.ajuste());
        igual("900", nota.total());
    }

    @Test
    void usaLaTasaConLaQueSeVendio() {
        List<Vendido> v = List.of(vendido(1, "1", "105", "0"));
        igual("5", CreditNoteRules.calcular(ANULACION, v, n("105"), n("0"), n("5"), null, null).iva());
        igual("0", CreditNoteRules.calcular(ANULACION, v, n("105"), n("0"), n("0"), null, null).iva());
    }

    @Test
    void unTipoDesconocidoOUnRegaloNoSeAcreditan() {
        List<Vendido> v = List.of(vendido(1, "1", "100", "0"), vendido(2, "1", "0", "0"));
        falla("cambio", v, "100", "0", List.of(new Pedido(1L, n("1"))), null);
        assertTrue(falla(DEVOLUCION, v, "100", "0", List.of(new Pedido(2L, n("1"))), null).contains("no tiene valor"));
    }

    @Test
    void loDevueltoSinRenglonSeReparteEntreLosDelMismoProducto() {
        List<Vendido> v = List.of(vendido(1, "1", "10", "0"), vendido(2, "3", "30", "0"));
        Map<Long, BigDecimal> r = CreditNoteRules.repartirPorProducto(v, Map.of(5L, n("2")));
        igual("1", r.get(1L));
        igual("1", r.get(2L));
    }

    private static Vendido vendido(long id, String cantidad, String importe, String devuelto) {
        return new Vendido(id, "Artículo " + id, 5L, n(cantidad), n(importe), n(devuelto));
    }

    private static String falla(String tipo, List<Vendido> v, String total, String acreditado, List<Pedido> p, BigDecimal monto) {
        return assertThrows(IllegalStateException.class,
                () -> CreditNoteRules.calcular(tipo, v, n(total), n(acreditado), IVA, p, monto)).getMessage();
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, n(esperado).compareTo(real), "esperaba " + esperado + " y dio " + real);
    }

    /** 2 quintales son 200 libras: el importe va por quintal y la existencia por libra. */
    @Test
    void seDevuelveEnLaUnidadVendida() {
        Vendido v = new Vendido(1L, "Clavo", 1L, n("2"), n("1180"), n("0"), "Quintal", n("200"), n("0"));
        Nota nota = CreditNoteRules.calcular(DEVOLUCION, List.of(v), n("1180"), n("0"), IVA, List.of(new Pedido(1L, n("1"))), null);
        assertEquals(0, n("590").compareTo(nota.total()));
        assertEquals(0, n("100").compareTo(nota.renglones().get(0).existencia()));
        assertEquals(0, n("50").compareTo(CreditNoteRules.existencia(v, n("0.5"))));
        assertThrows(IllegalStateException.class, () -> CreditNoteRules.calcular(DEVOLUCION, List.of(v), n("1180"), n("0"), IVA,
                List.of(new Pedido(1L, n("0.0001"))), null), "la existencia guarda tres decimales");
    }

    /** Una pulgada son 0.0254 metros: de una en una se redondea, pero al final vuelve todo lo que salió. */
    @Test
    void laUltimaDevolucionRegresaLoQueFalte() {
        BigDecimal salio = n("0.076");   // 3 × 0.0254 = 0.0762
        BigDecimal regresado = n("0");
        for (int i = 0; i < 3; i++) {
            Vendido v = new Vendido(1L, "Perfil", 1L, n("3"), n("30"), new BigDecimal(i), "Pulgada", salio, regresado);
            regresado = regresado.add(CreditNoteRules.existencia(v, BigDecimal.ONE));
        }
        assertEquals(0, salio.compareTo(regresado));
    }
}
