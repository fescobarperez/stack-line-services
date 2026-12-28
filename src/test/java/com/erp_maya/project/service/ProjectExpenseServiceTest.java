package com.erp_maya.project.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.accounting.service.CashAccountService;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.bank.service.BancoDePrueba;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.domain.ProjectCost;
import com.erp_maya.project.dto.ProjectDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El gasto anotado en un proyecto deja su partida según de dónde salió el dinero, y borrarlo la devuelve. */
class ProjectExpenseServiceTest {

    private final LibroDePrueba libro = new LibroDePrueba();
    private final BancoDePrueba banco = new BancoDePrueba();
    private final ProjectExpenseService servicio = new ProjectExpenseService(libro.posting, libro.libro,
            new CashAccountService(libro.cuentas, null, libro.posting, libro.tenant) {
                @Override public void require(PostingCase caso, Long cuenta) {}
            }, banco, banco.repositorio);

    @Test
    void deLaCajaEsCostoDelProyectoEnSuCentro() {
        ProjectCost c = gasto("labor", "250", LocalDate.now());
        servicio.contabilizar(proyecto(), c, pide("caja", null, null));
        assertEquals(List.of("D 510101 250.00", "C 110101 250.00"), libro.renglones(0));
        assertEquals("Gasto PRY-1 · Jornales", libro.partidas.get(0).getDescription());
        assertTrue(libro.partidas.get(0).getLines().stream().allMatch(l -> Long.valueOf(8L).equals(l.getCostCenterId())));
        assertEquals("caja", c.getPaidWith());
        assertTrue(banco.movimientos.isEmpty());
    }

    @Test
    void delBancoSaleDeEsaCuentaYBorrarloLoDevuelve() {
        ProjectCost c = gasto("other", "780", LocalDate.now());
        servicio.contabilizar(proyecto(), c, pide("banco", 5L, "100"));   // una cuenta en dólares
        assertEquals(List.of("5 retiro -100 Gasto PRY-1 · Jornales"), banco.resumen());
        assertEquals(List.of("D 510101 780.00", "C 110102 780.00"), libro.renglones(0));

        servicio.deshacer(c);
        assertEquals("5 deposito 100 Gasto borrado · Gasto PRY-1 · Jornales", banco.resumen().get(1));
        assertEquals(0, libro.saldo("510101").signum());
        assertEquals(0, libro.saldo("110102").signum());
    }

    @Test
    void loQueYaEstaRegistradoNoSeRepite() {
        ProjectCost c = gasto("labor", "250", LocalDate.now());
        servicio.contabilizar(proyecto(), c, pide("registrado", null, null));
        servicio.deshacer(c);
        servicio.deshacer(gasto("labor", "250", LocalDate.now()));   // uno de antes, sin origen
        assertTrue(libro.partidas.isEmpty());
    }

    @Test
    void pideLoQueFalta() {
        assertTrue(falla("banco", gasto("other", "10", LocalDate.now())).contains("de qué cuenta bancaria"));
        assertTrue(falla("tarjeta", gasto("other", "10", LocalDate.now())).contains("caja, banco o registrado"));
        assertTrue(falla("caja", gasto("other", "0", LocalDate.now())).contains("mayor que cero"));
        assertTrue(falla("caja", gasto("other", "10", LocalDate.now().plusDays(3))).contains("no ha llegado"));
        assertTrue(libro.partidas.isEmpty());
    }

    private String falla(String origen, ProjectCost c) {
        return assertThrows(IllegalStateException.class, () -> servicio.contabilizar(proyecto(), c, pide(origen, null, null))).getMessage();
    }

    private static ProjectDtos.CostRequest pide(String origen, Long banco, String enElBanco) {
        return new ProjectDtos.CostRequest("other", BigDecimal.ONE, null, null, null, null, origen, null, banco,
                enElBanco == null ? null : new BigDecimal(enElBanco));
    }

    private static ProjectCost gasto(String tipo, String monto, LocalDate fecha) {
        ProjectCost c = new ProjectCost();
        c.setId(40L);
        c.setCompanyId(LibroDePrueba.EMPRESA);
        c.setSource(tipo);
        c.setDescription("Jornales");
        c.setAmount(new BigDecimal(monto));
        c.setCostDate(fecha);
        return c;
    }

    private static Project proyecto() {
        Project p = new Project();
        p.setCode("PRY-1");
        p.setCostCenterId(8L);
        return p;
    }
}
