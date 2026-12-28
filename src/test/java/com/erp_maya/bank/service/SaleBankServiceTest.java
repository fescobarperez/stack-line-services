package com.erp_maya.bank.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.bank.domain.BankAccount;
import com.erp_maya.bank.repository.BankAccountRepository;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.service.SalePaymentRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La tarjeta y la transferencia pasan de Caja al banco que las recibe, y regresan al anular. */
class SaleBankServiceTest {

    private final LibroDePrueba libro = new LibroDePrueba();
    private final BancoDePrueba banco = new BancoDePrueba();
    private Long tarjeta = 1L;
    private Long transferencia = 2L;
    private final SaleBankService servicio = new SaleBankService(LibroDePrueba.falso(BankAccountRepository.class, Map.of(
            "findByCompanyIdAndReceivesCardTrue", a -> cuenta(tarjeta),
            "findByCompanyIdAndReceivesTransferTrue", a -> cuenta(transferencia))),
            banco.repositorio, banco, libro.posting, libro.libro, libro.tenant);

    @Test
    void cadaMedioEntraASuBancoYElEfectivoSeQuedaEnCaja() {
        servicio.registrar(venta(1L, "FAC-1"), Map.of("efectivo", n("50"), "tarjeta", n("100"), "transferencia", n("30"), "cheque", n("20")));
        assertEquals(List.of("1 deposito 100 Tarjeta FAC-1", "2 deposito 30 Transferencia FAC-1"), banco.resumen());
        assertEquals(List.of("D 110102 100.00", "C 110101 100.00"), libro.renglones(0));
        assertEquals(2, libro.partidas.size());
    }

    @Test
    void sinCuentaMarcadaTodoQuedaEnCaja() {
        tarjeta = null;
        transferencia = null;
        servicio.registrar(venta(1L, "FAC-1"), SalePaymentRules.porMedio("tarjeta", n("100")));
        assertTrue(banco.movimientos.isEmpty());
        assertTrue(libro.partidas.isEmpty());
    }

    @Test
    void laNotaDeCreditoSaleDelBanco() {
        servicio.registrar(venta(2L, "NCR-1"), SalePaymentRules.porMedio("tarjeta", n("-40")));
        assertEquals(List.of("1 retiro -40 Tarjeta NCR-1"), banco.resumen());
        assertEquals(List.of("C 110102 40.00", "D 110101 40.00"), libro.renglones(0));
    }

    @Test
    void anularDevuelveAlMismoBancoAunqueHoyLoRecibaOtro() {
        Sale venta = venta(1L, "FAC-1");
        servicio.registrar(venta, SalePaymentRules.porMedio("tarjeta", n("100")));
        tarjeta = 9L;
        servicio.deshacer(venta);
        assertEquals("1 retiro -100 Anulación FAC-1", banco.resumen().get(1));
        assertEquals(0, libro.saldo("110102").signum());
        assertEquals(0, libro.saldo("110101").signum());
        servicio.deshacer(venta(8L, "FAC-8"));   // una que no pasó por el banco
        assertEquals(2, banco.movimientos.size());
    }

    private static Optional<BankAccount> cuenta(Long id) {
        return Optional.ofNullable(id).map(x -> {
            BankAccount a = new BankAccount();
            a.setId(x);
            return a;
        });
    }

    private static Sale venta(Long id, String numero) {
        Sale s = new Sale();
        s.setId(id);
        s.setDocNumber(numero);
        return s;
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }
}
