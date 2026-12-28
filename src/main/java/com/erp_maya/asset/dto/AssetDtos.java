package com.erp_maya.asset.dto;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class AssetDtos {

    private AssetDtos() {}

    @Serdeable
    public record Request(@Size(max = 20) String assetCode, @NotBlank String name, String category,
                          BigDecimal purchaseCost, LocalDate acquiredDate, String serial, Long branchId,
                          String status, BigDecimal depreciationRate, Integer usefulLifeYears, String notes) {}

    @Serdeable
    public record Response(Long id, String assetCode, String name, String category, BigDecimal purchaseCost,
                           LocalDate acquiredDate, String serial, Long branchId, String status,
                           BigDecimal depreciationRate, Integer usefulLifeYears,
                           BigDecimal accumulatedDepreciation, BigDecimal bookValue,
                           LocalDate disposalDate, Long disposalJournalEntryId, String notes) {}

    /**
     * Baja del activo. La partida contable es automática: usa las cuentas
     * configuradas en Configuración (company_settings). No se eligen por baja.
     */
    @Serdeable
    public record DisposeRequest(LocalDate disposalDate, String notes) {}

    /** Lo que un activo pierde de valor en un mes. */
    @Serdeable
    public record MonthLine(Long assetId, String assetCode, String name, String category, BigDecimal amount,
                            boolean registered) {}

    /** Un renglón de la partida que se va a registrar, con la cuenta de la plantilla de la empresa. */
    @Serdeable
    public record EntryLine(String accountCode, String accountName, String description, BigDecimal debit,
                            BigDecimal credit) {}

    /**
     * La depreciación de un mes.
     *
     * @param pending        lo que falta registrar
     * @param registered     lo que ya se registró
     * @param entry          la partida de lo que falta; vacía si no falta nada
     * @param problem        por qué no se puede registrar, o null
     * @param earlierPending de los doce meses anteriores, los que tienen algo sin registrar (AAAA-MM)
     */
    @Serdeable
    public record Month(String period, List<MonthLine> assets, BigDecimal pending, BigDecimal registered,
                        List<EntryLine> entry, String problem, List<String> earlierPending) {}

    @Serdeable
    public record MonthRequest(@NotBlank String period) {}

    @Serdeable
    public record DepreciationResponse(Long id, LocalDate periodDate, BigDecimal depreciationAmount,
                                       BigDecimal accumulatedAmount, BigDecimal bookValue) {}
}
