package com.erp_maya.loyalty.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class LoyaltyDtos {

    private LoyaltyDtos() {}

    /**
     * Inscribe a un cliente. El nombre, NIT y contacto salen de su ficha.
     *
     * @param memberCode número de tarjeta si la empresa ya las imprimió; vacío, el siguiente correlativo
     */
    @Serdeable
    public record AccountRequest(@NotNull Long clientId, @Nullable @Size(max = 20) String memberCode,
                                 @Nullable LocalDate joinDate) {}

    /** `tier` es el código del nivel, calculado con los puntos ganados y los niveles configurados. */
    @Serdeable
    public record AccountResponse(Long id, String memberCode, Long clientId, String name, String nit,
                                  String phone, String email, Integer pointsBalance, BigDecimal totalSpent,
                                  String tier, LocalDate joinDate, LocalDate lastPurchaseDate,
                                  Integer pointsEarned, Integer pointsRedeemed,
                                  /** Cuándo vencen sus puntos si no vuelve a comprar. Nulo: no vencen. */
                                  @Nullable LocalDate expiresOn) {}

    /** Ajuste a mano: `bonus` regala puntos; `ajuste` corrige hacia arriba o hacia abajo. Points con signo. */
    @Serdeable
    public record MovementRequest(@NotBlank String movementType, @NotNull Integer points,
                                  @Nullable @Size(max = 60) String reference) {}

    /** Tipos: earned, redeemed, bonus, ajuste, reversed (anulación o nota de crédito) y expired. */
    @Serdeable
    public record MovementResponse(Long id, Long accountId, String movementType, Integer points,
                                   Long saleId, String reference, BigDecimal amount, LocalDate movementDate) {}

    // ── Reglas del programa (/api/loyalty/program) ───────────────────────

    /** Un nivel: se alcanza al haber ganado `minPoints` y multiplica lo que da cada compra. */
    @Serdeable
    public record Tier(@Nullable @Size(max = 30) String code, @NotBlank @Size(max = 40) String name,
                       @NotNull Integer minPoints, @NotNull BigDecimal multiplier) {}

    @Serdeable
    public record Bonus(boolean active, @NotNull BigDecimal multiplier) {}

    /** No se suman: si una compra cumple varios, vale el mayor. */
    @Serdeable
    public record Bonuses(@NotNull @Valid Bonus weekend, @NotNull @Valid Bonus birthday,
                          @NotNull @Valid Bonus firstOfMonth) {}

    /**
     * @param pointsPerQ10 puntos por cada Q10 pagados
     * @param pointValue   quetzales que vale un punto al canjearlo
     * @param expiryMonths meses sin comprar para que venzan; 0 = no vencen
     * @param earnOnCredit si las ventas al crédito también dan puntos
     */
    @Serdeable
    public record Program(@NotNull BigDecimal pointsPerQ10, @NotNull BigDecimal pointValue,
                          @NotNull Integer expiryMonths, boolean earnOnCredit,
                          @NotEmpty @Valid List<Tier> tiers, @NotNull @Valid Bonuses bonuses) {}
}
