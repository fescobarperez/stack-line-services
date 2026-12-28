package com.erp_maya.receivable.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.domain.ClientBalance;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.receivable.domain.ClientAdvance;
import com.erp_maya.receivable.domain.Payment;
import com.erp_maya.receivable.repository.ClientAdvanceRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lo que se paga sin deber va a Anticipos; al facturar pasa a Clientes y, si se anula, regresa. */
class ClientAdvanceServiceTest {

    private static final long CLIENTE = 29L;
    private static final long PROYECTO = 3L;

    private final LibroDePrueba libro = new LibroDePrueba();
    private final List<ClientAdvance> anticipos = new ArrayList<>();
    private BigDecimal saldoCliente = BigDecimal.ZERO;
    private BigDecimal facturado = BigDecimal.ZERO;
    private BigDecimal cobrado = BigDecimal.ZERO;
    private final ClientAdvanceService servicio = new ClientAdvanceService(
            LibroDePrueba.falso(ClientAdvanceRepository.class, Map.of(
                    "save", a -> { anticipos.add((ClientAdvance) a[0]); return a[0]; },
                    "lockClient", a -> Optional.of(a[1]),
                    "findByCompanyIdAndClientId", a -> List.copyOf(anticipos),
                    "findByCompanyIdAndSaleId", a -> anticipos.stream().filter(x -> a[1].equals(x.getSaleId())).toList())),
            LibroDePrueba.falso(ClientBalanceRepository.class, Map.of("findById", a -> Optional.of(new ClientBalance() {
                @Override public BigDecimal getBalance() { return saldoCliente; }
            }))),
            LibroDePrueba.falso(SaleRepository.class, Map.of("creditForProject", a -> facturado)),
            LibroDePrueba.falso(PaymentRepository.class, Map.of("paidForProject", a -> cobrado)),
            libro.posting, libro.tenant);

    @Test
    void loQuePasaDeLaDeudaEsAnticipo() {
        igual("0", ClientAdvanceService.excedente(n("100"), n("250")));
        igual("40", ClientAdvanceService.excedente(n("100"), n("60")));
        igual("100", ClientAdvanceService.excedente(n("100"), n("0")));
        igual("100", ClientAdvanceService.excedente(n("100"), n("-500")));
    }

    @Test
    void elAnticipoDeUnProyectoSeUsaAlFacturarloYRegresaAlAnular() {
        igual("400", servicio.anticipoDe(CLIENTE, PROYECTO, n("400")));
        cobrar("400", PROYECTO);
        assertEquals(List.of("D 110101 400.00", "C 210301 400.00"), libro.renglones(0));

        Sale otra = factura(10L, "500", 8L);   // de otro proyecto: no lo toca
        servicio.aplicar(otra);
        assertEquals(1, libro.partidas.size());

        Sale f = factura(11L, "1000", PROYECTO);
        servicio.aplicar(f);
        assertEquals(List.of("D 210301 400.00", "C 110201 400.00"), libro.renglones(1));
        igual("400", servicio.aplicadoA(11L));
        servicio.aplicar(factura(12L, "50", PROYECTO));   // ya no queda
        assertEquals(2, libro.partidas.size());

        servicio.liberar(f);
        igual("-400", libro.saldo("210301"));
        igual("0", servicio.aplicadoA(11L));
        servicio.aplicar(factura(13L, "150", PROYECTO));   // y vuelve a estar para otra
        igual("150", servicio.aplicadoA(13L));
        igual("-250", libro.saldo("210301"));
    }

    @Test
    void unaFacturaDeContadoNoLoUsa() {
        cobrar("400", null);
        Sale f = factura(11L, "1000", null);
        f.setCredit(false);
        servicio.aplicar(f);
        assertEquals(1, libro.partidas.size());
    }

    @Test
    void elAbonoDeUnProyectoSoloCubreLoQueDebeEseProyecto() {
        saldoCliente = n("900");   // debe 900, pero de este proyecto solo 300
        facturado = n("500");
        cobrado = n("200");
        igual("50", servicio.anticipoDe(CLIENTE, PROYECTO, n("350")));
        igual("0", servicio.anticipoDe(CLIENTE, null, n("350")));
    }

    @Test
    void conAnticipoGuardadoElSiguienteAbonoTambienLoEs() {
        cobrar("400", null);
        saldoCliente = n("-400");   // el saldo ya lo resta; en Clientes no hay nada
        igual("100", servicio.anticipoDe(CLIENTE, null, n("100")));
        // Factura 1,000 y usa los 400: debe 600, y de ahí para arriba vuelve a ser anticipo.
        servicio.aplicar(factura(11L, "1000", null));
        saldoCliente = n("600");
        igual("0", servicio.anticipoDe(CLIENTE, null, n("600")));
        igual("25", servicio.anticipoDe(CLIENTE, null, n("625")));
    }

    @Test
    void sinAnticipoNoDejaPartida() {
        servicio.recibir(pago("100", null), BigDecimal.ZERO, "Anticipo", "Hotel", null);
        assertTrue(libro.partidas.isEmpty());
        assertTrue(anticipos.isEmpty());
    }

    private void cobrar(String monto, Long proyecto) {
        servicio.recibir(pago(monto, proyecto), n(monto), "Anticipo REC-1", "Hotel", null);
    }

    private static Payment pago(String monto, Long proyecto) {
        Payment p = new Payment();
        p.setId(77L);
        p.setClient(cliente());
        p.setProjectId(proyecto);
        p.setAmount(n(monto));
        p.setReceiptNumber("REC-1");
        p.setPaymentDate(LibroDePrueba.hoy());
        return p;
    }

    private static Sale factura(Long id, String total, Long proyecto) {
        Sale s = new Sale();
        s.setId(id);
        s.setDocNumber("FAC-" + id);
        s.setClient(cliente());
        s.setCredit(true);
        s.setTotal(n(total));
        s.setProjectId(proyecto);
        return s;
    }

    private static Client cliente() {
        Client c = new Client();
        c.setId(CLIENTE);
        c.setName("Hotel");
        return c;
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, n(esperado).compareTo(real), "esperaba " + esperado + " y dio " + real);
    }
}
