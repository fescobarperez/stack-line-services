package com.erp_maya.accounting.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class AccountingPeriodDtos {

    private AccountingPeriodDtos() {}

    /** Un período nace siempre abierto. */
    @Serdeable
    public record Request(@NotBlank String name, @NotNull LocalDate startDate, @NotNull LocalDate endDate) {}

    /**
     * @param entries    cuántas partidas tiene
     * @param closesYear es el último del ejercicio: cerrarlo traslada el resultado del año
     * @param canClose   es el abierto más antiguo, el que toca cerrar
     * @param canReopen  es el último cerrado, el único que se puede reabrir
     */
    @Serdeable
    public record Response(Long id, String name, LocalDate startDate, LocalDate endDate, String status,
                           long entries, boolean closesYear, boolean canClose, boolean canReopen,
                           @Nullable Instant closedAt, @Nullable String closedBy,
                           @Nullable Instant reopenedAt, @Nullable String reopenedBy,
                           @Nullable String reopenReason) {}

    /** Lo que se ve antes de cerrar: qué está pendiente, el resultado y su traslado. */
    @Serdeable
    public record Closing(Long periodId, String name, List<Check> checks, boolean blocked, boolean needsConfirmation,
                          BigDecimal income, BigDecimal expenses, BigDecimal result, @Nullable YearClose yearClose) {}

    /**
     * Una revisión del cierre.
     *
     * @param code  qué se revisó ({@code PeriodClosingService}); la pantalla lo traduce
     * @param level {@code ok}, {@code warning} (se confirma) o {@code blocking} (no deja cerrar)
     * @param count cuántos pendientes hay
     * @param items los primeros, por su nombre
     */
    @Serdeable
    public record Check(String code, String level, long count, List<String> items) {}

    /** El traslado del resultado del año a su cuenta de capital. La cuenta va nula si falta elegirla. */
    @Serdeable
    public record YearClose(int year, BigDecimal result, @Nullable Long accountId,
                            @Nullable String accountCode, @Nullable String accountName) {}

    /** @param acceptWarnings quien cierra vio los pendientes que no bloquean y cierra igual */
    @Serdeable
    public record CloseRequest(@Nullable Boolean acceptWarnings) {}

    @Serdeable
    public record ReopenRequest(@Nullable String reason) {}

    @Serdeable
    public record ResultAccountRequest(@NotNull Long accountId) {}
}
