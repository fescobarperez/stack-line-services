package com.erp_maya.salud.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Insumos usados en una cita (fase 2a de insumos clínicos): la lista, su
 * cierre (con renglones o «sin insumos») y su reapertura.
 */
public final class SuppliesDtos {

    private SuppliesDtos() {}

    /**
     * Un renglón. Sin sucursal ni ubicación, sale de donde sugiere la cita (el
     * consultorio de su recurso o la bodega). Sin lote, al cerrar se toma el
     * que vence primero.
     */
    @Serdeable
    public record SupplyRequest(
            @NotNull Long productId,
            @NotNull BigDecimal quantity,
            @Nullable Long branchId,
            @Nullable Long locationId,
            @Nullable Long lotId,
            @Nullable @Size(max = 200) String notes) {}

    /** Cerrar la lista: con sus renglones, o `none` = no se usaron insumos (la lista debe estar vacía). */
    @Serdeable
    public record CloseRequest(@Nullable Boolean none) {}

    @Serdeable
    public record ReopenRequest(@NotBlank @Size(max = 300) String reason) {}

    /** Lo que salió de un lote para un renglón, ya cerrada la lista. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record UsedLot(@Nullable Long lotId, @Nullable String code, @Nullable LocalDate expiry, BigDecimal quantity) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SupplyView(
            Long id,
            Long productId,
            String sku,
            String productName,
            @Nullable String unit,
            boolean usesLots,
            /** Es una vacuna: al cerrar la lista pasa al carnet del paciente. */
            boolean vaccine,
            BigDecimal quantity,
            BigDecimal unitPrice,
            BigDecimal total,
            /** Costo promedio guardado al cerrar. */
            @Nullable BigDecimal unitCost,
            Long branchId,
            String branchName,
            @Nullable Long locationId,
            @Nullable String locationName,
            /** Lote elegido; nulo = el que vence primero. */
            @Nullable Long lotId,
            @Nullable String lotCode,
            @Nullable LocalDate lotExpiry,
            /** Con la lista abierta: lo disponible en ese lugar (y lote, si se eligió). */
            @Nullable BigDecimal available,
            /** Con la lista cerrada: de qué lotes salió. */
            List<UsedLot> used,
            @Nullable String notes,
            @Nullable String createdByName,
            Instant createdAt) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SuppliesView(
            Long appointmentId,
            String appointmentStatus,
            /** pendiente, registrados o sin_insumos. */
            String status,
            /** Si quien consulta puede agregar, cambiar o quitar renglones ahora. */
            boolean editable,
            /** Si quien consulta puede reabrir la lista ahora. */
            boolean canReopen,
            /** La cita tiene un cobro vigente: la lista no se puede reabrir. */
            boolean charged,
            @Nullable String closedByName,
            @Nullable Instant closedAt,
            /** De dónde salen por defecto los renglones nuevos. */
            @Nullable Long defaultBranchId,
            @Nullable String defaultBranchName,
            @Nullable Long defaultLocationId,
            @Nullable String defaultLocationName,
            List<SupplyView> items,
            BigDecimal total,
            /** Costo de lo consumido, con la lista cerrada. */
            @Nullable BigDecimal cost,
            /** Insumos del kit del tipo de cita que aún no están en la lista (0 si no se puede aplicar). */
            int kitPending) {}

    // ── Kit por tipo de cita (fase 2d) ───────────────────────────────────

    @Serdeable
    public record KitItemRequest(@NotNull Long productId, @NotNull BigDecimal quantity) {}

    /** El kit completo de un tipo de cita: reemplaza al anterior. */
    @Serdeable
    public record KitRequest(@NotNull @Size(max = 40) @Valid List<KitItemRequest> items) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record KitItemView(Long productId, String sku, String productName, @Nullable String unit,
                              BigDecimal quantity, @Nullable BigDecimal price,
                              /** Lleva existencias: se puede aplicar. */
                              boolean usable) {}

    // ── Varios insumos de una vez (fase 4: TINO) ─────────────────────────

    @Serdeable
    public record BatchItem(@NotNull Long productId, @NotNull BigDecimal quantity) {}

    /** Insumos que se agregan juntos a la lista, del lugar sugerido y con el lote que vence primero. */
    @Serdeable
    public record BatchRequest(@NotEmpty @Size(max = 30) @Valid List<BatchItem> items) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreviewLot(@Nullable String code, @Nullable LocalDate expiry, BigDecimal quantity) {}

    /**
     * Cómo quedaría un insumo: de qué lotes saldría (el orden real, el que
     * vence primero), lo disponible en ese lugar y si alcanza contando lo que
     * ya está en la lista; su precio (lo que se cobra) y su costo promedio.
     */
    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record PreviewItem(Long productId, String sku, String productName, @Nullable String unit,
                              BigDecimal quantity, BigDecimal alreadyListed, BigDecimal available, boolean shortage,
                              List<PreviewLot> lots, BigDecimal unitPrice, BigDecimal total,
                              BigDecimal unitCost, BigDecimal cost) {}

    /** Lo que se agregaría a la lista de la cita, sin guardar nada. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BatchPreview(Long appointmentId, Instant startsAt, String patientName, @Nullable String typeName,
                               String appointmentStatus, String suppliesStatus,
                               @Nullable String branchName, @Nullable String locationName,
                               List<PreviewItem> items, BigDecimal total, BigDecimal cost, List<String> warnings) {}

    // ── Trazabilidad (fase 3) ────────────────────────────────────────────

    /** Un paciente al que se le aplicó un lote: en qué cita, cuánto y de dónde salió. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record LotPatient(Long appointmentId, Instant startsAt, Long patientId, String patientName,
                             @Nullable String recordNumber, @Nullable String professionalName,
                             BigDecimal quantity, @Nullable String branchName, @Nullable String locationName) {}

    // ── Reporte de consumo (fase 2d) ─────────────────────────────────────

    /**
     * Citas con la lista cerrada en el periodo (con insumos o «sin insumos»),
     * lo que costaron sus insumos y su valor de venta (al precio registrado).
     * `avgCost` = costo ÷ citas: lo que cuesta en insumos cada cita.
     */
    @Serdeable
    public record ConsumptionTotals(int appointments, int withSupplies, BigDecimal cost, BigDecimal saleValue,
                                    BigDecimal avgCost) {}

    /** Un tipo de cita o un profesional. */
    @Serdeable
    public record ConsumptionRow(Long id, String name, int appointments, int withSupplies, BigDecimal cost,
                                 BigDecimal saleValue, BigDecimal avgCost) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProductConsumption(Long productId, String sku, String name, @Nullable String unit,
                                     BigDecimal quantity, int appointments, BigDecimal cost, BigDecimal saleValue) {}

    @Serdeable
    public record ConsumptionReport(LocalDate from, LocalDate to, ConsumptionTotals totals,
                                    List<ConsumptionRow> byType, List<ConsumptionRow> byProfessional,
                                    List<ProductConsumption> byProduct) {}
}
