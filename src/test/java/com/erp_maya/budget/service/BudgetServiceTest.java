package com.erp_maya.budget.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.dto.AccountMonthAggregate;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.budget.domain.Budget;
import com.erp_maya.budget.domain.BudgetLine;
import com.erp_maya.budget.dto.BudgetDtos;
import com.erp_maya.budget.repository.BudgetRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.costcenter.domain.CostCenter;
import com.erp_maya.costcenter.repository.CostCenterRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** El real de un presupuesto sale de las pólizas: cada movimiento en su mes, con su signo y una sola vez. */
class BudgetServiceTest {

    // Plan: 4 Ingresos › 41 Ventas · 5 Costos › 51 Gastos › 5101 Renta y 5102 Luz.
    private final Account ingresos = cuenta(1L, "4", null), ventas = cuenta(2L, "41", ingresos);
    private final Account costos = cuenta(3L, "5", null), gastos = cuenta(4L, "51", costos);
    private final Account renta = cuenta(5L, "5101", gastos), luz = cuenta(6L, "5102", gastos);

    private final Budget presupuesto = new Budget();
    private final List<AccountMonthAggregate> movimientos = new ArrayList<>();
    private final Map<String, Function<Object[], Object>> datos = new HashMap<>();
    private final BudgetService servicio = servicio();

    @Test
    void elIngresoEsHaberMenosDebeYElGastoDebeMenosHaber() {
        linea("41", true, 3, "1000");
        linea("5101", false, 3, "500");
        linea("5101", false, 4, "500");
        mover(ventas, null, 3, "posted", "100", "1300");
        mover(renta, null, 3, "posted", "450", "50");
        mover(renta, null, 5, "posted", "80", "0");   // mayo no está presupuestado

        BudgetDtos.Response r = servicio.get(1L);
        assertEquals(List.of("1200", "400", "0"), reales(r));
        // Ejecutado 1,600 de 2,000.
        assertEquals(new BigDecimal("80.00"), r.executionPct());
    }

    @Test
    void laCuentaAgrupadoraSumaSusHijasSinRepetirLasQueTienenLinea() {
        linea("5", false, 1, "1000");
        linea("5102", false, 1, "100");
        mover(renta, null, 1, "posted", "700", "0");
        mover(luz, null, 1, "posted", "90", "0");
        mover(ventas, null, 1, "posted", "0", "999");

        assertEquals(List.of("700", "90"), reales(servicio.get(1L)));
    }

    @Test
    void laLineaConCentroDeCostoSoloRecibeLosDeEseCentro() {
        linea("5101", false, 1, "100").setCostCenter(centro(8L));
        linea("51", false, 1, "100");
        mover(renta, 8L, 1, "posted", "10", "0");
        mover(renta, 9L, 1, "posted", "20", "0");
        mover(renta, null, 1, "posted", "40", "0");

        // Lo de otro centro, o sin centro, sube a la agrupadora: no se pierde ni se repite.
        assertEquals(List.of("10", "60"), reales(servicio.get(1L)));
    }

    @Test
    void elBorradorNoCuentaYLaReversadaDaCero() {
        linea("5101", false, 1, "100");
        linea("5101", false, 2, "100");
        mover(renta, null, 1, "draft", "999", "0");
        mover(renta, null, 1, "posted", "30", "0");
        // Póliza de enero reversada en febrero: la original queda 'void' y su espejo 'posted'.
        mover(renta, null, 1, "void", "50", "0");
        mover(renta, null, 2, "posted", "0", "50");

        assertEquals(List.of("80", "-50"), reales(servicio.get(1L)));
    }

    @Test
    void laCampanaRecibeElMismoRealPorDepartamento() {
        linea("41", true, 1, "9000").setDepartment("Ingresos");
        linea("5101", false, 1, "100").setDepartment("Administración");
        linea("5102", false, 1, "50").setDepartment("Administración");
        linea(null, false, 1, "70");
        mover(renta, null, 1, "posted", "120", "0");
        mover(luz, null, 1, "posted", "15", "0");

        assertEquals(List.of(new BudgetDtos.Execution(1L, "Administración", new BigDecimal("150"), new BigDecimal("135")),
                new BudgetDtos.Execution(1L, "Gastos", new BigDecimal("70"), BigDecimal.ZERO)), servicio.expensesByDepartment(2026));
        assertEquals(List.of(), servicio.expensesByDepartment(2025));
    }

    @Test
    void laLineaNuevaPideUnaCuentaDelPlanQueNoTengaLinea() {
        assertThrows(ResourceNotFoundException.class, () -> servicio.addLine(1L, pedido("6-030", null)));
        servicio.addLine(1L, pedido(" 5101 ", null));
        assertEquals(12, presupuesto.getLines().size());
        assertEquals("5101", presupuesto.getLines().get(0).getAccountCode());
        assertEquals(new BigDecimal("1200"), presupuesto.getTotalBudget());

        IllegalStateException e = assertThrows(IllegalStateException.class, () -> servicio.addLine(1L, pedido("5101", 7)));
        assertEquals("La cuenta 5101 ya tiene una línea en el presupuesto 2026", e.getMessage());
        // Sin cuenta puede haber varias, pero con otro nombre: la pantalla las juntaría en una.
        servicio.addLine(1L, pedido("", null));
        assertNull(presupuesto.getLines().get(12).getAccountCode());
        e = assertThrows(IllegalStateException.class, () -> servicio.addLine(1L, pedido(null, null)));
        assertEquals("Ya hay una línea «Línea» en Gastos", e.getMessage());
        assertEquals(24, presupuesto.getLines().size());
    }

    @Test
    void alElegirleCuentaLaLineaCompletaTomaSuReal() {
        servicio.addLine(1L, pedido(null, null));
        numerar();
        presupuesto.getLines().forEach(l -> l.setCostCenter(centro(8L)));
        mover(renta, 8L, 3, "posted", "80", "0");
        mover(renta, 8L, 7, "posted", "30", "0");

        // Sirve cualquiera de sus meses.
        servicio.updateLine(1L, 5L, cambio("5101", "Renta", new BigDecimal("250")));
        BudgetDtos.Response r = servicio.get(1L);
        assertEquals(List.of("0", "0", "80", "0", "0", "0", "30", "0", "0", "0", "0", "0"), reales(r));
        assertEquals(new BigDecimal("3000"), r.totalBudget());
        assertEquals(12, r.lines().stream().filter(l -> l.name().equals("Renta") && l.accountCode().equals("5101")
                && l.costCenterId() == 8L && l.department().equals("Gastos de Venta")).count());
    }

    @Test
    void sinMontoCadaMesConservaElSuyoYConMontoQuedanLosDoceIguales() {
        linea(null, false, 1, "10").setName("Luz");
        linea(null, false, 2, "20").setName("Luz");
        linea("5101", false, 1, "500").setName("Renta");
        numerar();

        servicio.updateLine(1L, 1L, cambio("5102", "Energía", null));
        assertEquals(List.of("10", "20", "500"), montos());
        assertEquals(new BigDecimal("530"), presupuesto.getTotalBudget());

        servicio.updateLine(1L, 2L, cambio("5102", "Energía", new BigDecimal("40")));
        assertEquals(13, presupuesto.getLines().size());
        assertEquals(new BigDecimal("980"), presupuesto.getTotalBudget());
        assertEquals(12, presupuesto.getLines().stream().filter(l -> "5102".equals(l.getAccountCode())).map(BudgetLine::getPeriodMonth).distinct().count());
    }

    @Test
    void elCodigoQueYaTraiaNoEstorbaPeroUnoNuevoDebeExistirYNoRepetirse() {
        linea("6-030", false, 1, "10").setName("Papelería");
        linea("5101", false, 1, "500").setName("Renta");
        numerar();

        servicio.updateLine(1L, 1L, cambio("6-030", "Papelería y útiles", null));
        assertEquals("Papelería y útiles", presupuesto.getLines().get(0).getName());
        assertThrows(ResourceNotFoundException.class, () -> servicio.updateLine(1L, 1L, cambio("6-031", "Papelería", null)));
        IllegalStateException e = assertThrows(IllegalStateException.class, () -> servicio.updateLine(1L, 1L, cambio("5101", "Papelería", null)));
        assertEquals("La cuenta 5101 ya tiene una línea en el presupuesto 2026", e.getMessage());
        // Rechazada, la línea queda como estaba.
        assertEquals("6-030", presupuesto.getLines().get(0).getAccountCode());
        // Guardar sin cambiar la cuenta no choca consigo misma.
        servicio.updateLine(1L, 2L, cambio("5101", "Renta", null));
        assertThrows(ResourceNotFoundException.class, () -> servicio.updateLine(1L, 99L, cambio(null, "X", null)));
    }

    @Test
    void dosLineasViejasSinCuentaConElMismoNombreQuedanEnUna() {
        for (String monto : List.of("10", "5")) for (int mes = 1; mes <= 12; mes++) linea(null, false, mes, monto).setName("Luz");
        numerar();
        // En la pantalla ya eran una, con la suma: al ponerle cuenta queda una fila por mes.
        servicio.updateLine(1L, 20L, cambio("5102", "Luz", null));
        assertEquals(Collections.nCopies(12, "15"), montos());
        assertEquals(new BigDecimal("180"), presupuesto.getTotalBudget());
        assertEquals(12, presupuesto.getLines().stream().map(BudgetLine::getPeriodMonth).distinct().count());
    }

    @Test
    void borrarQuitaTodosLosMesesYBajaElTotal() {
        servicio.addLine(1L, pedido("5101", null));
        servicio.addLine(1L, pedido("5102", null));
        numerar();
        servicio.deleteLine(1L, 15L);
        assertEquals(12, presupuesto.getLines().size());
        assertEquals(new BigDecimal("1200"), presupuesto.getTotalBudget());
        assertEquals(List.of("5101"), presupuesto.getLines().stream().map(BudgetLine::getAccountCode).distinct().toList());
    }

    @Test
    void unPresupuestoCerradoNoSeCambia() {
        servicio.addLine(1L, pedido("5101", null));
        numerar();
        presupuesto.setStatus("closed");
        for (Runnable intento : List.<Runnable>of(() -> servicio.addLine(1L, pedido("5102", null)),
                () -> servicio.updateLine(1L, 1L, cambio("5102", "Luz", null)), () -> servicio.deleteLine(1L, 1L))) {
            IllegalStateException e = assertThrows(IllegalStateException.class, intento::run);
            assertEquals("El presupuesto 2026 está cerrado y ya no se puede cambiar", e.getMessage());
        }
        assertEquals(12, servicio.get(1L).lines().size());
    }

    @Test
    void elBorradorSePoneEnVigorYElCerradoNo() {
        presupuesto.setStatus("draft");
        assertEquals("active", servicio.activate(1L).status());
        assertEquals("active", servicio.activate(1L).status());   // otro toque no cambia nada
        presupuesto.setStatus("closed");
        assertThrows(IllegalStateException.class, () -> servicio.activate(1L));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static List<String> reales(BudgetDtos.Response r) {
        return r.lines().stream().map(l -> l.actualAmount().toPlainString()).toList();
    }

    private BudgetLine linea(String cuenta, boolean ingreso, int mes, String monto) {
        BudgetLine l = new BudgetLine();
        l.setAccountCode(cuenta);
        l.setIsIncome(ingreso);
        l.setPeriodMonth(mes);
        l.setBudgetedAmount(new BigDecimal(monto));
        presupuesto.addLine(l);
        presupuesto.setTotalBudget(presupuesto.getTotalBudget().add(l.getBudgetedAmount()));
        return l;
    }

    private void mover(Account cuenta, Long centro, int mes, String estado, String debe, String haber) {
        movimientos.add(new AccountMonthAggregate(cuenta.getId(), centro, mes, estado, new BigDecimal(debe), new BigDecimal(haber)));
    }

    private static BudgetDtos.LineRequest pedido(String cuenta, Integer mes) {
        return new BudgetDtos.LineRequest(cuenta, "Línea", "Gastos", false, null, mes, new BigDecimal("100"));
    }

    private static BudgetDtos.LineUpdate cambio(String cuenta, String nombre, BigDecimal monto) {
        return new BudgetDtos.LineUpdate(cuenta, nombre, "Gastos de Venta", false, monto);
    }

    /** Ids como los pondría la base: 1, 2, 3… */
    private void numerar() {
        for (int i = 0; i < presupuesto.getLines().size(); i++) presupuesto.getLines().get(i).setId(i + 1L);
    }

    private List<String> montos() {
        return presupuesto.getLines().stream().map(l -> l.getBudgetedAmount().toPlainString()).toList();
    }

    private static Account cuenta(Long id, String codigo, Account padre) {
        Account a = new Account();
        a.setId(id);
        a.setCode(codigo);
        a.setParent(padre);
        return a;
    }

    private static CostCenter centro(Long id) {
        CostCenter c = new CostCenter();
        c.setId(id);
        return c;
    }

    /** Lo que no está en `datos` falla: consultar un presupuesto no debe guardar nada. */
    private BudgetService servicio() {
        presupuesto.setId(1L);
        presupuesto.setCompanyId(7L);
        presupuesto.setYear(2026);
        List<Account> plan = List.of(ingresos, ventas, costos, gastos, renta, luz);
        datos.put("findByIdAndCompanyId", a -> Optional.of(presupuesto));
        datos.put("findByCompanyIdAndYear", a -> a[1].equals(2026) ? Optional.of(presupuesto) : Optional.empty());
        datos.put("findByCompanyIdOrderByCode", a -> plan);
        datos.put("findByCompanyIdAndCode", a -> plan.stream().filter(c -> c.getCode().equals(a[1])).findFirst());
        datos.put("flush", a -> null);
        datos.put("aggregateByAccountAndMonth", a -> {
            assertEquals(List.of(7L, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31)), List.of(a));
            return movimientos;
        });
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        return new BudgetService(repo(BudgetRepository.class), repo(CostCenterRepository.class), repo(AccountRepository.class),
                repo(JournalEntryLineRepository.class), tenant);
    }

    private <T> T repo(Class<T> tipo) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = datos.get(m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + m.getName());
            return f.apply(args);
        }));
    }
}
