package com.erp_maya.budget.service;

import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.budget.domain.Budget;
import com.erp_maya.budget.domain.BudgetLine;
import com.erp_maya.budget.dto.BudgetDtos;
import com.erp_maya.budget.repository.BudgetRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.costcenter.repository.CostCenterRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.IntStream;

@Singleton
public class BudgetService {

    private static final List<Integer> DOCE_MESES = IntStream.rangeClosed(1, 12).boxed().toList();

    private final BudgetRepository budgets;
    private final CostCenterRepository costCenters;
    private final AccountRepository accounts;
    private final JournalEntryLineRepository movements;
    private final TenantContext tenant;

    public BudgetService(BudgetRepository budgets, CostCenterRepository costCenters, AccountRepository accounts,
                         JournalEntryLineRepository movements, TenantContext tenant) {
        this.budgets = budgets;
        this.costCenters = costCenters;
        this.accounts = accounts;
        this.movements = movements;
        this.tenant = tenant;
    }

    @Transactional
    public List<BudgetDtos.Response> list() {
        return budgets.findByCompanyIdOrderByYearDesc(tenant.getCompanyId())
                .stream().map(this::toResponse).toList();
    }

    @Transactional
    public BudgetDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    /** El gasto del año por departamento, con el mismo real de la pantalla: lo que compara el aviso de la campana. */
    @Transactional
    public List<BudgetDtos.Execution> expensesByDepartment(int year) {
        Budget b = budgets.findByCompanyIdAndYear(tenant.getCompanyId(), year).orElse(null);
        if (b == null) return List.of();
        Map<BudgetLine, BigDecimal> real = reales(b);
        Map<String, BudgetDtos.Execution> porDepartamento = new LinkedHashMap<>();
        for (BudgetLine l : b.getLines()) {
            if (Boolean.TRUE.equals(l.getIsIncome())) continue;
            String depto = clave(l).departamento();
            porDepartamento.merge(depto,
                    new BudgetDtos.Execution(b.getId(), depto, monto(l.getBudgetedAmount()), monto(real.get(l))),
                    (a, c) -> new BudgetDtos.Execution(b.getId(), depto, a.budgeted().add(c.budgeted()), a.actual().add(c.actual())));
        }
        return List.copyOf(porDepartamento.values());
    }

    @Transactional
    public BudgetDtos.Response create(BudgetDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        Budget budget = new Budget();
        budget.setCompanyId(companyId);
        budget.setYear(req.year());
        budget.setName(req.name());
        // «vigente» es como lo mandaba la pantalla antes.
        budget.setStatus(req.status() == null ? "draft" : "vigente".equals(req.status()) ? "active" : req.status());

        if (req.lines() != null) {
            for (BudgetDtos.LineRequest lr : req.lines()) {
                addExpanding(budget, lr);
            }
        }
        recomputeTotal(budget);
        return toResponse(budgets.save(budget));
    }

    /** Pone en vigor un borrador. Si ya lo está, no cambia nada. */
    @Transactional
    public BudgetDtos.Response activate(Long id) {
        Budget budget = editable(id);
        budget.setStatus("active");
        return toResponse(budget);
    }

    @Transactional
    public BudgetDtos.LineResponse addLine(Long budgetId, BudgetDtos.LineRequest req) {
        Budget budget = editable(budgetId);
        BudgetLine first = addExpanding(budget, req);
        recomputeTotal(budget);
        budgets.flush();   // las líneas nuevas toman su id
        return toLineResponse(first, reales(budget));
    }

    /** Corrige todos los meses de la línea. Con monto, los 12 quedan iguales; sin monto, cada uno conserva el suyo. */
    @Transactional
    public BudgetDtos.LineResponse updateLine(Long budgetId, Long lineId, BudgetDtos.LineUpdate req) {
        Budget budget = editable(budgetId);
        List<BudgetLine> filas = filasDe(budget, lineId);
        BudgetLine primera = filas.get(0);
        Clave nueva = clave(req.department(), req.isIncome(), req.accountCode(), req.name().trim());
        List<Integer> meses = req.budgetedAmount() != null ? DOCE_MESES
                : filas.stream().map(BudgetLine::getPeriodMonth).distinct().toList();
        // El código que ya traía se respeta aunque no esté en el plan: se puede corregir solo el nombre o el monto.
        if (!Objects.equals(nueva.cuenta(), clave(primera).cuenta())) exigirCuenta(nueva.cuenta());
        exigirUnica(budget, nueva, meses, filas);

        for (Integer mes : meses) {
            List<BudgetLine> delMes = filas.stream().filter(l -> Objects.equals(l.getPeriodMonth(), mes)).toList();
            BudgetLine fila = delMes.isEmpty() ? new BudgetLine() : delMes.get(0);
            if (delMes.isEmpty()) {
                fila.setPeriodMonth(mes);
                fila.setCostCenter(primera.getCostCenter());
                budget.addLine(fila);
            }
            fila.setAccountCode(nueva.cuenta());
            fila.setName(nueva.nombre());
            fila.setDepartment(req.department());
            fila.setIsIncome(Boolean.TRUE.equals(req.isIncome()));
            // Dos líneas viejas sin cuenta y con el mismo nombre se ven como una: queda una fila por mes, con la suma.
            fila.setBudgetedAmount(req.budgetedAmount() != null ? req.budgetedAmount() : suma(delMes));
            budget.getLines().removeAll(delMes.stream().skip(1).toList());
        }
        recomputeTotal(budget);
        budgets.flush();
        return toLineResponse(primera, reales(budget));
    }

    /** Quita la línea completa, con todos sus meses. */
    @Transactional
    public void deleteLine(Long budgetId, Long lineId) {
        Budget budget = editable(budgetId);
        budget.getLines().removeAll(filasDe(budget, lineId));
        recomputeTotal(budget);
        budgets.flush();
    }

    /** Agrega la línea; si periodMonth es null, la expande a los 12 meses. */
    private BudgetLine addExpanding(Budget budget, BudgetDtos.LineRequest lr) {
        List<Integer> meses = lr.periodMonth() != null ? List.of(lr.periodMonth()) : DOCE_MESES;
        Clave nueva = clave(lr.department(), lr.isIncome(), lr.accountCode(), lr.name());
        exigirCuenta(nueva.cuenta());
        exigirUnica(budget, nueva, meses, List.of());
        List<BudgetLine> filas = meses.stream().map(mes -> toLine(lr, mes)).toList();
        filas.forEach(budget::addLine);
        return filas.get(0);
    }

    /** La cuenta es de donde sale el real: si trae una, tiene que existir. */
    private void exigirCuenta(String codigo) {
        if (codigo != null && accounts.findByCompanyIdAndCode(tenant.getCompanyId(), codigo).isEmpty()) {
            throw new ResourceNotFoundException("La cuenta " + codigo + " no existe en el plan de cuentas");
        }
    }

    /** Una línea por cuenta y mes; sin cuenta, una por nombre, porque la pantalla las juntaría en una. */
    private static void exigirUnica(Budget budget, Clave nueva, List<Integer> meses, List<BudgetLine> propias) {
        boolean repetida = budget.getLines().stream()
                .filter(l -> !propias.contains(l) && meses.stream().anyMatch(mes -> Objects.equals(mes, l.getPeriodMonth())))
                .map(BudgetService::clave)
                .anyMatch(c -> nueva.cuenta() != null ? nueva.cuenta().equals(c.cuenta()) : nueva.equals(c));
        if (repetida) {
            throw new IllegalStateException(nueva.cuenta() != null
                    ? "La cuenta " + nueva.cuenta() + " ya tiene una línea en el presupuesto " + budget.getYear()
                    : "Ya hay una línea «" + nueva.nombre() + "» en " + nueva.departamento());
        }
    }

    /** Lo que distingue una línea de otra en la pantalla. En la base, cada línea tiene una fila por mes. */
    private record Clave(String departamento, String cuenta, String nombre) {}

    private static Clave clave(String departamento, Boolean ingreso, String cuenta, String nombre) {
        boolean sinDepartamento = departamento == null || departamento.isBlank();
        return new Clave(sinDepartamento ? (Boolean.TRUE.equals(ingreso) ? "Ingresos" : "Gastos") : departamento,
                BudgetActuals.codigo(cuenta), nombre == null ? "" : nombre);
    }

    private static Clave clave(BudgetLine l) {
        return clave(l.getDepartment(), l.getIsIncome(), l.getAccountCode(), l.getName());
    }

    /** Todas las filas de la línea a la que pertenece esa. */
    private static List<BudgetLine> filasDe(Budget budget, Long lineId) {
        Clave clave = budget.getLines().stream().filter(l -> lineId.equals(l.getId())).findFirst().map(BudgetService::clave)
                .orElseThrow(() -> new ResourceNotFoundException("Línea " + lineId + " no encontrada"));
        return budget.getLines().stream().filter(l -> clave(l).equals(clave)).toList();
    }

    private BudgetLine toLine(BudgetDtos.LineRequest lr, Integer mes) {
        BudgetLine line = new BudgetLine();
        line.setAccountCode(BudgetActuals.codigo(lr.accountCode()));
        line.setName(lr.name());
        line.setDepartment(lr.department());
        line.setIsIncome(lr.isIncome() != null ? lr.isIncome() : Boolean.FALSE);
        line.setPeriodMonth(mes);
        line.setBudgetedAmount(lr.budgetedAmount() != null ? lr.budgetedAmount() : BigDecimal.ZERO);
        if (lr.costCenterId() != null) {
            costCenters.findByIdAndCompanyId(lr.costCenterId(), tenant.getCompanyId()).ifPresent(line::setCostCenter);
        }
        return line;
    }

    private static void recomputeTotal(Budget budget) {
        budget.setTotalBudget(suma(budget.getLines()));
    }

    private static BigDecimal suma(List<BudgetLine> filas) {
        return filas.stream().map(l -> monto(l.getBudgetedAmount())).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Lo contabilizado en cada línea. No se guarda: consultar un presupuesto no escribe. */
    private Map<BudgetLine, BigDecimal> reales(Budget b) {
        if (b.getLines().stream().allMatch(l -> BudgetActuals.codigo(l.getAccountCode()) == null)) return Map.of();
        LocalDate enero = LocalDate.of(b.getYear(), 1, 1);
        return BudgetActuals.porLinea(b.getLines(), accounts.findByCompanyIdOrderByCode(b.getCompanyId()),
                movements.aggregateByAccountAndMonth(b.getCompanyId(), enero, enero.plusYears(1).minusDays(1)));
    }

    private static BigDecimal monto(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }

    private Budget find(Long id) {
        return budgets.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Presupuesto " + id + " no encontrado"));
    }

    private Budget editable(Long id) {
        Budget budget = find(id);
        if ("closed".equals(budget.getStatus())) {
            throw new IllegalStateException("El presupuesto " + budget.getYear() + " está cerrado y ya no se puede cambiar");
        }
        return budget;
    }

    private static BudgetDtos.LineResponse toLineResponse(BudgetLine l, Map<BudgetLine, BigDecimal> real) {
        return new BudgetDtos.LineResponse(l.getId(), l.getAccountCode(), l.getName(), l.getDepartment(), l.getIsIncome(),
                l.getCostCenter() != null ? l.getCostCenter().getId() : null,
                l.getPeriodMonth(), l.getBudgetedAmount(), monto(real.get(l)));
    }

    private BudgetDtos.Response toResponse(Budget b) {
        Map<BudgetLine, BigDecimal> real = reales(b);
        BigDecimal ejecutado = real.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal pct = b.getTotalBudget().signum() == 0 ? BigDecimal.ZERO
                : ejecutado.multiply(new BigDecimal("100")).divide(b.getTotalBudget(), 2, RoundingMode.HALF_UP);
        return new BudgetDtos.Response(b.getId(), b.getYear(), b.getName(), b.getStatus(), b.getTotalBudget(), pct,
                b.getLines().stream().map(l -> toLineResponse(l, real)).toList());
    }
}
