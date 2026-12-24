package com.erp_maya.accounting.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Respuestas de los reportes contables derivados (balance de comprobación y estados financieros). */
public final class AccountingReportDtos {

    private AccountingReportDtos() {}

    /** Fila del balance de comprobación: débitos, créditos y saldo por cuenta. */
    @Serdeable
    public record TrialBalanceRow(Long accountId, String code, String name, String normalBalance,
                                  BigDecimal debit, BigDecimal credit, BigDecimal balance) {}

    @Serdeable
    public record TrialBalance(Long periodId, List<TrialBalanceRow> rows,
                               BigDecimal totalDebit, BigDecimal totalCredit) {}

    /** Línea de un estado financiero (una cuenta de detalle con su saldo natural). */
    @Serdeable
    public record StatementLine(String code, String name, BigDecimal amount) {}

    /**
     * Balance general: saldos acumulados hasta el fin del período (`asOf`), o de
     * todas las pólizas si no se pide uno. El resultado que aún no se traslada a
     * capital va aparte y ya está sumado en `totalEquity`.
     *
     * @param currentYearResult lo ganado o perdido en el año `fiscalYear`
     * @param priorYearsResult  lo de años anteriores que nadie ha cerrado
     * @param transferredResult lo que el cierre del ejercicio ya llevó a su cuenta de
     *                          capital; cero si el año sigue abierto. No se suma: ya está en `equity`
     */
    @Serdeable
    public record BalanceSheet(Long periodId, @Nullable LocalDate asOf, int fiscalYear,
                               List<StatementLine> assets, List<StatementLine> liabilities, List<StatementLine> equity,
                               BigDecimal currentYearResult, BigDecimal priorYearsResult,
                               BigDecimal transferredResult,
                               BigDecimal totalAssets, BigDecimal totalLiabilities, BigDecimal totalEquity,
                               BigDecimal totalLiabilitiesAndEquity) {}

    @Serdeable
    public record IncomeStatement(Long periodId,
                                  List<StatementLine> income, List<StatementLine> expenses,
                                  BigDecimal totalIncome, BigDecimal totalExpenses, BigDecimal netIncome) {}
}
