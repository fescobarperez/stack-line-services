package com.erp_maya.accounting.service;

import java.math.BigDecimal;

/**
 * En qué parte de los estados financieros va una cuenta y con qué signo.
 *
 * El signo lo pone el grupo, no la naturaleza de la cuenta: la depreciación
 * acumulada es acreedora y vive en el activo, así que resta. Con el signo de
 * la cuenta sumaba.
 *
 * Lógica pura, sin base de datos, para probarla sola.
 */
enum StatementGroup {
    ASSET(true), LIABILITY(false), EQUITY(false), INCOME(false), EXPENSE(true);

    private final boolean debitNature;

    StatementGroup(boolean debitNature) {
        this.debitNature = debitNature;
    }

    /**
     * Las clases 1, 2 y 3 son del balance; todas las demás son de resultados.
     * Ninguna se descarta: si una clase quedara fuera, el balance no cuadraría.
     *
     * @param code        el código de la cuenta; su primer carácter es la clase
     * @param classNature la naturaleza de la cuenta de nivel 1 de esa clase, o
     *                    null si el catálogo no la tiene
     */
    static StatementGroup of(String code, String classNature) {
        char clase = code == null || code.isEmpty() ? ' ' : code.charAt(0);
        return switch (clase) {
            case '1' -> ASSET;
            case '2' -> LIABILITY;
            case '3' -> EQUITY;
            default -> "credit".equals(classNature) || (classNature == null && clase == '4') ? INCOME : EXPENSE;
        };
    }

    boolean isResult() {
        return this == INCOME || this == EXPENSE;
    }

    /** Lo que la cuenta aporta a su grupo: negativo si le resta. */
    BigDecimal amount(BigDecimal debit, BigDecimal credit) {
        return debitNature ? debit.subtract(credit) : credit.subtract(debit);
    }
}
