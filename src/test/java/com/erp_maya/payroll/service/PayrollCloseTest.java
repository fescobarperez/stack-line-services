package com.erp_maya.payroll.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.accounting.service.PeriodGuard;
import com.erp_maya.payroll.domain.Employee;
import com.erp_maya.payroll.domain.PayrollPeriod;
import com.erp_maya.payroll.dto.PayrollDtos;
import com.erp_maya.payroll.repository.EmployeeRepository;
import com.erp_maya.payroll.repository.PayrollPeriodRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.erp_maya.accounting.LibroDePrueba.falso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Cerrar la planilla deja su partida, una sola vez. */
class PayrollCloseTest {

    private static final YearMonth MES = YearMonth.now(PeriodGuard.GUATEMALA).minusMonths(2);

    private final LibroDePrueba libro = new LibroDePrueba();
    private final List<PayrollPeriod> periodos = new ArrayList<>();
    private final List<Employee> empleados = new ArrayList<>(List.of(empleado("Ana", "10000"), empleado("Luis", "3500.55")));
    private final PayrollService planilla = new PayrollService(
            falso(PayrollPeriodRepository.class, Map.of(
                    "findByCompanyIdAndPeriodCode", a -> periodos.stream().filter(p -> p.getPeriodCode().equals(a[1])).findFirst(),
                    "findByIdAndCompanyId", a -> Optional.of(periodos.get(0)),
                    "save", a -> { PayrollPeriod p = (PayrollPeriod) a[0]; p.setId(5L); periodos.add(p); return p; },
                    "update", a -> a[0])),
            falso(EmployeeRepository.class, Map.of("findByCompanyIdAndStatus", a -> empleados)), libro.posting, libro.tenant);

    @Test
    void laPartidaCuadraConLoQueSaleEnLaPlanilla() {
        generar();
        var igss = planilla.igssReport(5L);
        planilla.close(5L);

        assertEquals("closed", periodos.get(0).getStatus());
        var p = libro.partidas.get(0);
        assertEquals(List.of("payroll", 5L, "PL-1", MES.atEndOfMonth()), List.of(p.getSourceType(), p.getSourceId(), p.getReference(), p.getEntryDate()));
        assertEquals("Planilla de Mes de prueba", p.getDescription());
        // 13,500.55 de sueldos y 500 de bonificación; IGSS 483.00 + 169.08 y 1,067.00 + 373.51; ISR 225.85.
        assertEquals(List.of("D 520101 14000.55", "D 520105 1440.51", "C 210401 13122.62", "C 210402 2092.59", "C 210203 225.85"), libro.renglones(0));
        assertEquals(0, igss.totalIgss().compareTo(new BigDecimal("2092.59")));
        assertEquals(0, periodos.get(0).getTotal().compareTo(new BigDecimal("13122.62")));
    }

    @Test
    void soloSeCierraUnaVezYConLosSueldosCalculados() {
        planilla.create(pedido());
        assertTrue(alCerrar().contains("Primero genera la planilla"));
        generar();
        planilla.close(5L);
        assertEquals("Esta planilla ya está cerrada.", alCerrar());
        assertEquals(1, libro.partidas.size());
    }

    @Test
    void sinEmpleadosNoHayNadaQueCerrar() {
        empleados.clear();
        generar();
        assertTrue(alCerrar().contains("no tiene empleados"));
    }

    @Test
    void sinPlantillaNoSeCierraYDiceCualFalta() {
        generar();
        libro.conPlantillas = false;
        assertTrue(alCerrar().contains("«Cierre de planilla»"));
        assertEquals("processed", periodos.get(0).getStatus());
    }

    @Test
    void conElMesCerradoSuPartidaVaConFechaDeHoy() {
        libro.cerrados.add(MES);
        generar();
        planilla.close(5L);
        assertEquals(LibroDePrueba.hoy(), libro.partidas.get(0).getEntryDate());
    }

    private void generar() { planilla.generate(pedido()); }

    private String alCerrar() { return assertThrows(IllegalStateException.class, () -> planilla.close(5L)).getMessage(); }

    private static PayrollDtos.PeriodRequest pedido() {
        return new PayrollDtos.PeriodRequest("PL-1", "Mes de prueba", MES.getMonthValue(), MES.getYear());
    }

    private static Employee empleado(String nombre, String salario) {
        Employee e = new Employee();
        e.setName(nombre);
        e.setSalary(new BigDecimal(salario));
        return e;
    }
}
