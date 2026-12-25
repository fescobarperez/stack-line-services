package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalTemplateLine;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.common.TenantContext;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Las cuentas de donde puede salir, o a donde puede entrar, el efectivo.
 *
 * Son las del mismo grupo que la cuenta de respaldo de la plantilla y que las
 * de caja y banco de la empresa (en el catálogo inicial, «Efectivo y
 * equivalentes»): quien agregue otra caja en ese grupo la ve aquí sin
 * configurar nada. Antes se ofrecía cualquier cuenta de saldo deudor, y se
 * podía pagar «desde» Inventario.
 */
@Singleton
public class CashAccountService {

    /** Las cuentas de caja y banco de la empresa: dicen cuál es el grupo aunque la plantilla use otra. */
    private static final List<String> KEYS = List.of("posting.cash", "posting.bank");

    private final AccountRepository accounts;
    private final PostingService posting;
    private final TenantContext tenant;

    public CashAccountService(AccountRepository accounts, PostingService posting, TenantContext tenant) {
        this.accounts = accounts;
        this.posting = posting;
        this.tenant = tenant;
    }

    /** Las que se pueden elegir en ese caso de uso; primero la de su plantilla. */
    @Transactional
    public List<Account> list(PostingCase useCase) {
        Account fallback = posting.templateFor(useCase).stream().flatMap(t -> t.getLines().stream())
                .filter(l -> Boolean.TRUE.equals(l.getUsesDocumentAccount()) && l.getAccount() != null)
                .map(JournalTemplateLine::getAccount).findFirst().orElse(null);
        Set<Long> known = KEYS.stream().flatMap(k -> posting.accountIdForKey(k).stream()).collect(Collectors.toSet());
        return of(accounts.findByCompanyIdOrderByCode(tenant.getCompanyId()), fallback, known);
    }

    /** Rechaza una cuenta que no sea de caja ni de banco. Nula pasa: se usará la de la plantilla. */
    @Transactional
    public void require(PostingCase useCase, @Nullable Long accountId) {
        if (accountId == null) return;
        Account chosen = accounts.findById(accountId)
                .filter(a -> a.getCompanyId().equals(tenant.getCompanyId()))
                .map(AccountStatusRules::exigirHabilitada)
                .orElseThrow(() -> new IllegalStateException("La cuenta de caja elegida no existe."));
        if (list(useCase).stream().noneMatch(a -> a.getId().equals(chosen.getId()))) {
            throw new IllegalStateException("La cuenta " + chosen.getCode() + " · " + chosen.getName()
                    + " no es de caja ni de banco. Elige otra.");
        }
    }

    /**
     * @param all      el catálogo de la empresa, por código
     * @param fallback la cuenta de la plantilla, que va primero; nula si no tiene
     * @param known    las de caja y banco de la empresa. Sin ellas ni la de la plantilla no
     *                 hay cómo saber cuál es el grupo: se ofrecen todas las de saldo deudor
     */
    static List<Account> of(List<Account> all, @Nullable Account fallback, Set<Long> known) {
        List<Account> usable = all.stream().filter(a -> Boolean.TRUE.equals(a.getAllowsEntries())
                && !Boolean.FALSE.equals(a.getActive()) && "debit".equals(a.getNormalBalance())).toList();
        List<Account> seeds = all.stream().filter(a -> known.contains(a.getId())
                || (fallback != null && a.getId().equals(fallback.getId()))).toList();
        if (seeds.isEmpty()) return usable;

        Set<Long> group = new HashSet<>();
        seeds.stream().filter(a -> a.getParent() != null).forEach(a -> group.add(a.getParent().getId()));
        // Un subgrupo («Cajas de sucursal») también cuenta, con todo lo que cuelgue de él.
        boolean grew = !group.isEmpty();
        while (grew) {
            grew = false;
            for (Account a : all) {
                if (a.getParent() != null && group.contains(a.getParent().getId())) grew |= group.add(a.getId());
            }
        }
        // Una cuenta sin grupo cuenta ella sola. El orden por código se conserva: solo sube la de la plantilla.
        return usable.stream().filter(a -> group.contains(a.getId()) || seeds.contains(a))
                .sorted(Comparator.comparing(a -> fallback == null || !a.getId().equals(fallback.getId()))).toList();
    }
}
