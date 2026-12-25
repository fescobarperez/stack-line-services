package com.erp_maya.accounting.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Contratos del cuadre entre el inventario de la contabilidad y el de la bodega. */
public final class InventoryCheckDtos {

    private InventoryCheckDtos() {}

    @Serdeable
    public record AccountRef(Long id, String code, String name) {}

    /** Un renglón de la partida que se registraría. */
    @Serdeable
    public record Line(String code, String name, BigDecimal debit, BigDecimal credit) {}

    /** El último cuadre registrado. El monto es lo que cambió el inventario del libro, con signo. */
    @Serdeable
    public record Last(Long entryId, LocalDate date, BigDecimal amount) {}

    /**
     * @param ledger       saldo de las cuentas de inventario
     * @param warehouse    lo que vale la existencia de las sucursales, a costo promedio
     * @param inTransit    lo que va en camino entre sucursales: ya salió de una y no entra en la otra
     * @param difference   bodega más tránsito menos libro; positiva si a la contabilidad le falta
     * @param withoutCost  productos con existencia pero sin costo: cuentan como cero
     * @param accounts     las cuentas que se compararon
     * @param choosable    si la plantilla deja elegir la contrapartida
     * @param counterpartId la contrapartida usada para armar la partida; nula si falta elegirla
     * @param lines        la partida que quedaría; vacía si no hay diferencia
     * @param problem      por qué no se puede registrar, o nulo
     */
    @Serdeable
    public record Check(BigDecimal ledger, BigDecimal warehouse, BigDecimal inTransit, BigDecimal difference,
                        long withoutCost, List<AccountRef> accounts, boolean choosable, @Nullable Long counterpartId,
                        List<Line> lines, @Nullable String problem, @Nullable Last last) {}

    /** {@code difference}: la que vio quien lo registra. Si ya no es esa, no se asienta nada. */
    @Serdeable
    public record Request(@NotNull BigDecimal difference, @Nullable Long counterpartId) {}
}
