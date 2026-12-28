package com.erp_maya.pos.service;

import com.erp_maya.accounting.LibroDePrueba;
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

    private void cerrar(String contado) {
        CashRegister r = new CashRegister();
        r.setId(4L);
        r.setStatus("open");
        r.setBusinessDate(LocalDate.now());
        r.setOpeningAmount(new BigDecimal("500"));
        r.setSalesCash(new BigDecimal("1600"));
        r.setRefunds(new BigDecimal("100"));
        new CashRegisterService(LibroDePrueba.falso(CashRegisterRepository.class, Map.of(
                "findByIdAndCompanyId", a -> Optional.of(r), "update", a -> a[0])),
                null, null, null, libro.posting, libro.tenant)
                .close(4L, new CashRegisterDtos.CloseRequest(new BigDecimal(contado)));
    }
}
