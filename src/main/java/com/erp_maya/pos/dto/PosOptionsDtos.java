package com.erp_maya.pos.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Cómo vende la caja de la empresa, y el crédito del cliente de la venta. */
public final class PosOptionsDtos {

    private PosOptionsDtos() {}

    /** Configuración → Punto de venta. @param stockPolicy avisar, autorizar o bloquear */
    @Serdeable
    public record Options(boolean creditEnabled, boolean creditRequiresLimit, String stockPolicy) {}

    /**
     * @param limit     nulo = sin límite definido
     * @param balance   lo que debe hoy; negativo si tiene saldo a favor
     * @param available lo que le queda del límite; negativo si ya lo pasó, nulo si no tiene límite
     * @param dueDate   cuándo vencería una venta de hoy, según su plazo
     * @param allowed   se le puede vender al crédito en la caja
     * @param reason    por qué no: off (apagado), blocked (cliente bloqueado) o no_limit
     */
    @Serdeable
    public record Credit(Long clientId, @Nullable BigDecimal limit, BigDecimal balance, @Nullable BigDecimal available,
                         int paymentTerms, LocalDate dueDate, boolean allowed, @Nullable String reason) {}
}
