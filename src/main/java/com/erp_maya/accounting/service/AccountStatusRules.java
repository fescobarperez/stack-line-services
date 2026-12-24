package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;

/**
 * Una cuenta suspendida no entra en partidas nuevas. Todo el que vaya a usar
 * una cuenta en una partida —manual, automática o de un activo fijo— pasa por
 * aquí, para que la regla sea una sola y el mensaje también.
 *
 * Reversar una partida vieja no pasa por aquí a propósito: es su espejo, y
 * corrige el libro aunque la cuenta ya se haya suspendido.
 */
public final class AccountStatusRules {

    private AccountStatusRules() {}

    public static boolean suspendida(Account a) {
        return Boolean.FALSE.equals(a.getActive());
    }

    /** La misma cuenta, o un error que dice cuál es y qué hacer. */
    public static Account exigirHabilitada(Account a) {
        if (suspendida(a)) {
            throw new IllegalStateException("La cuenta " + a.getCode() + " · " + a.getName()
                    + " está suspendida y no se puede usar en partidas. Habilítala en Contabilidad → Plan de cuentas"
                    + " o elige otra.");
        }
        return a;
    }
}
