package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.JournalEntryLineRepository;
import com.erp_maya.accounting.repository.JournalTemplateRepository;
import com.erp_maya.accounting.service.AccountUsage.Kind;
import com.erp_maya.accounting.service.AccountUsage.Use;
import com.erp_maya.asset.service.AssetService;
import com.erp_maya.bank.domain.BankAccount;
import com.erp_maya.bank.repository.BankAccountRepository;
import com.erp_maya.budget.repository.BudgetRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/** Junta de todos los módulos dónde se usa una cuenta contable ({@link AccountUsage}). */
@Singleton
public class AccountUsageService {

    /**
     * Los ajustes que guardan el id de una cuenta y que alguien lee al
     * contabilizar. Las demás claves posting.* son de antes de las plantillas:
     * ya nadie las consulta, así que no cuentan como uso.
     */
    static final Map<String, String> AJUSTES = Map.of(
            "posting.bank", "bank_payments",
            DefaultPostingTemplates.RESULT_ACCOUNT_KEY, "year_close",
            AssetService.KEY_ASSET_ACCOUNT, "asset_disposal",
            AssetService.KEY_DEPR_ACCOUNT, "asset_disposal",
            AssetService.KEY_LOSS_ACCOUNT, "asset_disposal");

    private final AccountRepository accounts;
    private final JournalEntryLineRepository lines;
    private final JournalTemplateRepository templates;
    private final BankAccountRepository bankAccounts;
    private final CompanySettingRepository settings;
    private final BudgetRepository budgets;

    public AccountUsageService(AccountRepository accounts, JournalEntryLineRepository lines,
                               JournalTemplateRepository templates, BankAccountRepository bankAccounts,
                               CompanySettingRepository settings, BudgetRepository budgets) {
        this.accounts = accounts;
        this.lines = lines;
        this.templates = templates;
        this.bankAccounts = bankAccounts;
        this.settings = settings;
        this.budgets = budgets;
    }

    @Transactional
    public AccountUsage of(Account a) {
        List<Use> usos = new ArrayList<>();
        agregar(usos, Kind.SUBACCOUNTS, accounts.findByParentIdOrderByCode(a.getId()),
                Account::getCode, h -> !AccountStatusRules.suspendida(h));

        long movimientos = lines.countByAccountId(a.getId());
        if (movimientos > 0) usos.add(new Use(Kind.MOVEMENTS, movimientos, List.of(), List.of()));

        agregar(usos, Kind.TEMPLATES, templates.findUsingAccount(a.getId()),
                JournalTemplate::getName, t -> Boolean.TRUE.equals(t.getActive()));
        agregar(usos, Kind.BANK_ACCOUNTS, bankAccounts.findByGlAccountId(a.getId()),
                AccountUsageService::nombre, b -> !"inactive".equalsIgnoreCase(b.getStatus()));

        List<String> ajustes = ajustesDe(a).stream()
                .map(s -> AJUSTES.get(s.getSettingKey())).filter(x -> x != null).distinct().sorted().toList();
        agregar(usos, Kind.SETTINGS, ajustes, Function.identity(), x -> true);

        // Un presupuesto no genera partidas: impide borrarla, no suspenderla.
        agregar(usos, Kind.BUDGETS, budgets.findYearsUsingAccount(a.getCompanyId(), a.getCode()),
                String::valueOf, y -> false);
        return new AccountUsage(usos);
    }

    /** Los ajustes de la empresa que apuntan a esta cuenta. */
    List<CompanySetting> ajustesDe(Account a) {
        String id = String.valueOf(a.getId());
        return settings.findByCompanyId(a.getCompanyId()).stream()
                .filter(s -> s.getSettingKey().startsWith("posting.") || AJUSTES.containsKey(s.getSettingKey()))
                .filter(s -> s.getSettingValue() != null && id.equals(s.getSettingValue().trim()))
                .toList();
    }

    private static <T> void agregar(List<Use> usos, Kind kind, List<T> donde,
                                    Function<T, String> nombre, Predicate<T> impideSuspender) {
        if (donde.isEmpty()) return;
        usos.add(new Use(kind, donde.size(), donde.stream().map(nombre).toList(),
                donde.stream().filter(impideSuspender).map(nombre).toList()));
    }

    private static String nombre(BankAccount b) {
        return b.getAlias() != null && !b.getAlias().isBlank() ? b.getAlias() : b.getBankName();
    }
}
