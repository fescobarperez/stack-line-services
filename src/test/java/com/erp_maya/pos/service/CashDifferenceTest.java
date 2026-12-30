package com.erp_maya.pos.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.pos.domain.CashCount;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.pos.dto.CashRegisterDtos;
import com.erp_maya.pos.repository.CashRegisterRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lo que falta o sobra en la gaveta al cerrar el turno deja su partida; si cuadra, ninguna. */
class CashDifferenceTest {

    private final LibroDePrueba libro = new LibroDePrueba();

    @Test
    void elFaltanteSaleDeCajaComoGasto() {
        cerrar("1328");
        assertEquals(List.of("D 520108 672.00", "C 110101 672.00"), libro.renglones(0));
        assertEquals("cash_shift", libro.partidas.get(0).getSourceType());
        assertTrue(libro.partidas.get(0).getDescription().startsWith("Faltante al cerrar Caja · turno 4"));
    }

    @Test
    void elSobranteEntraACaja() {
        cerrar("2015.50");
        assertEquals(List.of("D 110101 15.50", "C 520108 15.50"), libro.renglones(0));
    }

    @Test
    void siCuadraNoHayPartida() {
        cerrar("2000");
        assertTrue(libro.partidas.isEmpty());
    }

    @Test
    void elConteoSeGuardaConLoQueHabia() {
        CashRegisterDtos.Response r = cerrar("2000.75", billetes("100", 20), billetes("50", 0), monedas("0.25", 3));
        assertEquals(List.of(billetes("100", 20), monedas("0.25", 3)), r.cashCount());
        assertEquals(new BigDecimal("0.75"), r.difference());
    }

    @Test
    void sinContarPorDenominacionNoQuedaConteo() {
        assertNull(cerrar("2000").cashCount());
    }

    @Test
    void siElConteoNoSumaLoContadoNoSeCierra() {
        String motivo = assertThrows(IllegalStateException.class, () -> cerrar("2000", billetes("100", 19))).getMessage();
        assertEquals("Los billetes y monedas suman Q 1900.00 y el efectivo contado dice Q 2000.00. Revisa el conteo.", motivo);
        assertThrows(IllegalStateException.class, () -> cerrar("2000", billetes("100", 21), billetes("100", -1)));
        assertThrows(IllegalStateException.class, () -> cerrar("2000", new CashCount("vale", new BigDecimal("2000"), 1)));
        assertTrue(libro.partidas.isEmpty());
    }

    private static CashCount billetes(String valor, int cuantos) { return new CashCount(CashCount.BILLETE, new BigDecimal(valor), cuantos); }
    private static CashCount monedas(String valor, int cuantas) { return new CashCount(CashCount.MONEDA, new BigDecimal(valor), cuantas); }

    private CashRegisterDtos.Response cerrar(String contado, CashCount... conteo) {
        CashRegister r = new CashRegister();
        r.setId(4L);
        r.setStatus("open");
        r.setBusinessDate(LocalDate.now());
        r.setOpeningAmount(new BigDecimal("500"));
        r.setSalesCash(new BigDecimal("1600"));
        r.setRefunds(new BigDecimal("100"));
        return new CashRegisterService(LibroDePrueba.falso(CashRegisterRepository.class, Map.of(
                "findByIdAndCompanyId", a -> Optional.of(r), "update", a -> a[0])),
                null, null, null, libro.posting, libro.tenant)
                .close(4L, new CashRegisterDtos.CloseRequest(new BigDecimal(contado), List.of(conteo)));
    }
}
