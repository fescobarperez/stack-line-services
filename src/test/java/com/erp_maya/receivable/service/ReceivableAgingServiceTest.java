package com.erp_maya.receivable.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.receivable.dto.AgingDtos.Aging;
import com.erp_maya.receivable.repository.CreditSaleRepository;
import com.erp_maya.receivable.repository.ClientAdvanceRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Que las notas de crédito bajen lo que se debe y que lo pagado de más no se pierda. */
class ReceivableAgingServiceTest {

    private final List<Object[]> facturas = new ArrayList<>();
    private final List<Object[]> notas = new ArrayList<>();
    private final List<Object[]> abonos = new ArrayList<>();
    private final List<Object[]> aCuenta = new ArrayList<>();

    @Test
    void laNotaBajaSuFacturaYNoSeCobra() {
        factura(1L, "1344");
        nota(1L, "336");
        abono(1L, "500");
        Aging a = saldos();
        assertEquals(1, a.openCount());
        igual("336", a.invoices().get(0).credited());
        igual("508", a.invoices().get(0).outstanding());
        igual("508", a.netReceivable());
        igual("0", a.unapplied());
    }

    @Test
    void loQuePasaDeLoDebidoQuedaAFavor() {
        factura(1L, "112");
        abono(1L, "500");                 // pagó 388 de más
        factura(2L, "1000");
        abono(2L, "1000");
        nota(2L, "300");                  // devolvió después de pagar
        nota(99L, "50");                  // de una venta de contado, a su cuenta
        abono(98L, "20");                 // a un documento que ya no es de crédito
        aCuenta.add(new Object[]{29L, "Hotel", n("10")});
        Aging a = saldos();
        assertEquals(0, a.openCount());
        igual("768", a.unapplied());
        igual("-768", a.netReceivable());
        igual("-768", a.byClient().get(0).total());
        assertEquals("Hotel", a.byClient().get(0).clientName());
    }

    @Test
    void elAnticipoAplicadoBajaSuFacturaYYaNoEstaAFavor() {
        factura(1L, "1000");
        aCuenta.add(new Object[]{29L, "Hotel", n("400")});
        aplicados.add(new Object[]{1L, 29L, n("300")});
        aplicados.add(new Object[]{55L, 29L, n("90")});   // de una factura que ya no está abierta
        Aging a = saldos();
        igual("700", a.invoices().get(0).outstanding());
        igual("100", a.unapplied());
        igual("600", a.netReceivable());   // el neto no cambia: 1,000 − 400
    }

    private final List<Object[]> aplicados = new ArrayList<>();

    private void factura(Long id, String total) {
        facturas.add(new Object[]{id, "FAC-" + id, 29L, "Hotel", Instant.now(), n(total), LocalDate.now().plusDays(30)});
    }

    private void nota(Long venta, String total) { notas.add(new Object[]{29L, "Hotel", venta, n(total)}); }

    private void abono(Long venta, String monto) { abonos.add(new Object[]{venta, n(monto), 29L, "Hotel"}); }

    private Aging saldos() {
        CreditSaleRepository ventas = repo(CreditSaleRepository.class);
        PaymentRepository pagos = repo(PaymentRepository.class);
        return new ReceivableAgingService(ventas, pagos, repo(ClientAdvanceRepository.class), new TenantContext() {
            @Override public Long getCompanyId() { return 7L; }
        }).aging();
    }

    @SuppressWarnings("unchecked")
    private <T> T repo(Class<T> tipo) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> switch (m.getName()) {
            case "creditSales" -> facturas;
            case "creditNotes" -> notas;
            case "paidBySale" -> abonos;
            case "unappliedByClient" -> aCuenta;
            case "appliedBySale" -> aplicados;
            default -> throw new AssertionError(m.getName());
        });
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, n(esperado).compareTo(real), "esperaba " + esperado + " y dio " + real);
    }
}
