package com.erp_maya.budget.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.dto.AccountMonthAggregate;
import com.erp_maya.budget.domain.BudgetLine;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Lo contabilizado en cada línea de presupuesto. Lógica pura, sin base de datos.
 *
 * Un movimiento cuenta una sola vez: en la línea de su cuenta o, si esa no está
 * presupuestada, en la de la cuenta agrupadora más cercana. Una línea con
 * centro de costo solo recibe los movimientos de ese centro.
 */
final class BudgetActuals {

    private BudgetActuals() {}

    static Map<BudgetLine, BigDecimal> porLinea(List<BudgetLine> lineas, List<Account> plan,
                                                List<AccountMonthAggregate> movimientos) {
        Map<Long, Account> cuentas = plan.stream().collect(Collectors.toMap(Account::getId, Function.identity()));
        Map<String, BudgetLine> lineaDe = new HashMap<>();
        for (BudgetLine l : lineas) {
            String codigo = codigo(l.getAccountCode());
            if (codigo != null) lineaDe.put(codigo + "|" + l.getPeriodMonth(), l);
        }
        Map<BudgetLine, BigDecimal> real = new HashMap<>();
        for (AccountMonthAggregate m : movimientos) {
            // La anulada sí cuenta: su reversa está contabilizada aparte y entre
            // las dos dan cero, cada una en su fecha. Así cuadra con el Mayor.
            if ("draft".equals(m.status())) continue;
            for (Account c = cuentas.get(m.accountId()); c != null; c = padre(c, cuentas)) {
                BudgetLine l = lineaDe.get(c.getCode() + "|" + m.month());
                if (l == null || (l.getCostCenter() != null && !l.getCostCenter().getId().equals(m.costCenterId()))) continue;
                BigDecimal neto = m.debit().subtract(m.credit());
                real.merge(l, Boolean.TRUE.equals(l.getIsIncome()) ? neto.negate() : neto, BigDecimal::add);
                break;
            }
        }
        return real;
    }

    /** El código sin espacios, o null si la línea no tiene cuenta. */
    static String codigo(String crudo) {
        return crudo == null || crudo.isBlank() ? null : crudo.trim();
    }

    private static Account padre(Account c, Map<Long, Account> cuentas) {
        return c.getParent() == null ? null : cuentas.get(c.getParent().getId());
    }
}
