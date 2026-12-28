package com.erp_maya.inventory.dto;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class StockDtos {

    private StockDtos() {}

    /**
     * Existencia de un producto en una sucursal, ubicación y lote.
     *
     * `available` es lo que se puede usar: cero si el lote está vencido, en
     * cuarentena o retirado. `quantity` sigue siendo lo que hay físicamente.
     * Sin `locationId`, el saldo está en la bodega de la sucursal.
     */
    @Serdeable
    public record StockRow(Long id, Long productId, String sku, String productName,
                           Long branchId, String branchName, BigDecimal quantity,
                           String batch, LocalDate expiry,
                           @Nullable Long lotId, @Nullable String lotStatus, boolean expired,
                           BigDecimal available,
                           @Nullable Long locationId, @Nullable String locationName) {}

    /** Renglón del kardex. `sku` es el código con que la empresa conoce el producto. */
    @Serdeable
    public record Movement(Long id, Long productId, @Nullable String sku, String productName, Long branchId, String branchName,
                           String movementType, BigDecimal quantity, String refType, String refId,
                           Long userId, Instant createdAt,
                           @Nullable Long lotId, @Nullable String lotCode, @Nullable LocalDate lotExpiry,
                           @Nullable String userName,
                           @Nullable Long locationId, @Nullable String locationName) {}

    /**
     * Ajuste manual de inventario (delta con signo), en la bodega o en una
     * ubicación (`locationId`).
     *
     * En un producto con lotes, una entrada pide el lote: `lotId` si ya existe,
     * o su código en `batch` y su vencimiento en `expiry`. Una salida sin lote
     * sale del que vence primero.
     */
    @Serdeable
    public record AdjustmentRequest(@NotNull Long productId, @NotNull Long branchId,
                                    @NotNull BigDecimal quantity, String batch, String note,
                                    @Nullable LocalDate expiry, @Nullable Long lotId,
                                    @Nullable Long locationId, @Nullable @Size(max = 20) String reason) {}

    /** Saldo de un lote en una sucursal y ubicación: una fila de la pestaña de lotes y vencimientos. */
    @Serdeable
    public record LotRow(Long lotId, Long productId, String sku, String productName, String unit,
                         String code, @Nullable LocalDate expiry, @Nullable Long daysLeft,
                         String status, boolean expired,
                         Long branchId, String branchName, BigDecimal quantity,
                         @Nullable Long locationId, @Nullable String locationName) {}

    /** Baja por vencimiento (o daño) de un lote en una sucursal y ubicación. Sin cantidad, todo lo que hay. */
    @Serdeable
    public record WriteOffRequest(@NotNull Long branchId, @Nullable BigDecimal quantity,
                                  @Nullable @Size(max = 300) String note, @Nullable Long locationId) {}

    /** Cambio de estado de un lote: activo, cuarentena o retirado. */
    @Serdeable
    public record LotStatusRequest(@NotBlank String status, @Nullable @Size(max = 300) String note) {}

    // ── Ubicaciones ──────────────────────────────────────────────────────

    /** Un consultorio u otro punto con existencias propias dentro de una sucursal. */
    @Serdeable
    public record LocationRow(Long id, Long branchId, String branchName, String name, String kind,
                              @Nullable Long saludResourceId, boolean active) {}

    @Serdeable
    public record LocationRequest(@NotNull Long branchId, @NotBlank @Size(max = 80) String name,
                                  @Nullable String kind, @Nullable Long saludResourceId,
                                  @Nullable Boolean active) {}

    /**
     * Movimiento interno entre la bodega y un consultorio (o entre dos
     * ubicaciones) de la misma sucursal. `fromLocationId` nulo = la bodega; lo
     * mismo `toLocationId`. Con lotes, sale del que vence primero (o del
     * indicado) y entra con el mismo lote y vencimiento.
     */
    @Serdeable
    public record RelocationRequest(@NotNull Long productId, @NotNull Long branchId,
                                    @Nullable Long fromLocationId, @Nullable Long toLocationId,
                                    @NotNull BigDecimal quantity, @Nullable Long lotId,
                                    @Nullable @Size(max = 300) String note) {}

    // ── Mínimos ──────────────────────────────────────────────────────────

    /** Mínimo y punto de reorden de un producto en una sucursal y ubicación, con lo disponible ahí. */
    @Serdeable
    public record LevelRow(Long branchId, String branchName, @Nullable Long locationId, @Nullable String locationName,
                           BigDecimal minQty, @Nullable BigDecimal reorderQty, BigDecimal available) {}

    @Serdeable
    public record LevelInput(@NotNull Long branchId, @Nullable Long locationId,
                             @NotNull BigDecimal minQty, @Nullable BigDecimal reorderQty) {}

    @Serdeable
    public record LevelsRequest(@NotNull @Valid List<LevelInput> levels) {}

    // ── Alertas ──────────────────────────────────────────────────────────

    /**
     * Una alerta de inventario.
     *
     * `type`: expired (lote vencido con existencia) · expiring (vence pronto) ·
     * attention (vence dentro del plazo de atención) · below_min (bajo el
     * mínimo) · reorder (en el punto de reorden). `severity`: danger · warning.
     * Sin `branchId`, es el mínimo general del producto (todas las sucursales).
     */
    @Serdeable
    public record AlertItem(String key, String type, String severity,
                            Long productId, String sku, String productName, @Nullable String unit,
                            @Nullable Long branchId, @Nullable String branchName,
                            @Nullable Long locationId, @Nullable String locationName,
                            @Nullable Long lotId, @Nullable String lotCode, @Nullable LocalDate expiry,
                            @Nullable Long daysLeft, BigDecimal quantity,
                            @Nullable BigDecimal minQty, @Nullable BigDecimal reorderQty) {}

    /**
     * Todas las alertas y su resumen por tipo. `actionable` es lo que pide
     * acción (todo menos «attention»): es el número del menú.
     */
    @Serdeable
    public record AlertReport(Map<String, Long> summary, long actionable, List<AlertItem> items) {}

    /** «Enviarme una prueba» del resumen por WhatsApp: si salió, qué dijo y el resumen. */
    @Serdeable
    public record AlertTestResult(boolean sent, String message, @Nullable String summary) {}

    // ── Consultas para el asistente (TINO) ───────────────────────────────

    /** Un lote encontrado por su código, con lo que queda en total (todas las sucursales). */
    @Serdeable
    public record LotInfo(Long lotId, Long productId, String sku, String productName, @Nullable String unit,
                          String code, @Nullable LocalDate expiry, @Nullable Long daysLeft, String status,
                          boolean expired, BigDecimal quantity) {}

    /**
     * Qué reponer: los productos bajo el mínimo o en el punto de reorden, con
     * la cantidad para volver al punto de reorden (o al mínimo, si no tiene) y
     * el consumo de los últimos `days` días en ese lugar: en un consultorio, lo
     * que se usó ahí; en la bodega, lo de toda la sucursal (la bodega la
     * abastece); sin sucursal (mínimo general), lo de todas.
     * `coverageDays`: para cuántos días alcanza lo disponible a ese ritmo.
     */
    @Serdeable
    public record ReorderRow(String type, Long productId, String sku, String productName, @Nullable String unit,
                             @Nullable Long branchId, @Nullable String branchName,
                             @Nullable Long locationId, @Nullable String locationName,
                             BigDecimal available, @Nullable BigDecimal minQty, @Nullable BigDecimal reorderQty,
                             BigDecimal suggested, BigDecimal consumption, int days,
                             @Nullable BigDecimal coverageDays) {}
}
