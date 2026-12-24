package com.erp_maya.accounting.dto;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

public final class AccountDtos {

    private AccountDtos() {}

    @Serdeable
    public record Request(@NotBlank String code, @NotBlank String name, Long parentId,
                          Integer level, @NotBlank String normalBalance, Boolean allowsEntries) {}

    @Serdeable
    public record Response(Long id, String code, String name, Long parentId, String parentCode,
                           Integer level, String normalBalance, Boolean allowsEntries, Boolean active) {}

    /** Dónde se usa la cuenta, para decir en pantalla por qué no se puede eliminar o suspender. */
    @Serdeable
    public record Usage(boolean canDelete, boolean canSuspend, List<UsageItem> items) {}

    /**
     * @param kind     subaccounts, movements, templates, bank_accounts, settings o budgets
     * @param names    cuáles son; vacío en los movimientos. En settings, bank_payments o asset_disposal
     * @param blocking los que además impiden suspenderla
     */
    @Serdeable
    public record UsageItem(String kind, long count, List<String> names, List<String> blocking) {}
}
