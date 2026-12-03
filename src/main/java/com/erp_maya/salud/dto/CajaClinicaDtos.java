package com.erp_maya.salud.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.erp_maya.pos.dto.SaleDtos;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * Caja de la clínica (fase 2b de insumos clínicos): la cola de citas por
 * cobrar, la cuenta de una o varias citas y su cobro con una sola factura.
 */
public final class CajaClinicaDtos {

    private CajaClinicaDtos() {}

    // ── Cola ─────────────────────────────────────────────────────────────

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record QueueItem(
            Long appointmentId,
            Instant startsAt,
            String status,
            Long patientId,
            String patientName,
            String recordNumber,
            Long professionalId,
            String professionalName,
            String typeName,
            @Nullable BigDecimal price,
            /** pendiente, registrados o sin_insumos. */
            String suppliesStatus,
            /** Si la lista de insumos permite facturar ya. */
            boolean suppliesReady,
            @Nullable String encounterStatus,
            /** Responsable de pago del paciente, si tiene. */
            @Nullable Long payerClientId,
            @Nullable String payerName) {}

    // ── Cuenta ───────────────────────────────────────────────────────────

    @Serdeable
    public record PreviewRequest(@NotEmpty @Size(max = 20) List<Long> appointmentIds) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SupplyLine(Long productId, String name, @Nullable String unit, BigDecimal quantity,
                             BigDecimal unitPrice, BigDecimal total) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AppointmentAccount(
            Long appointmentId,
            Instant startsAt,
            String status,
            Long patientId,
            String patientName,
            Long typeId,
            String typeName,
            String professionalName,
            /** Precio del tipo de cita; nulo si no tiene. */
            @Nullable BigDecimal price,
            /** Paquetes del paciente que sirven para esta cita, el sugerido primero. */
            List<CajaDtos.PatientPackageView> packages,
            String suppliesStatus,
            boolean suppliesReady,
            List<SupplyLine> supplies,
            BigDecimal suppliesTotal,
            @Nullable String encounterStatus) {}

    /** A quién se puede facturar: responsable, paciente, consumidor final u otro cliente. */
    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record BillTo(@Nullable Long clientId, String name, @Nullable String nit,
                         /** responsable, paciente, cf u otro. */
                         String kind) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Account(
            List<AppointmentAccount> appointments,
            BillTo billTo,
            List<BillTo> billToOptions,
            /** Quien cobra tiene su turno de caja abierto. */
            boolean cashRegisterOpen,
            boolean requireSuppliesClosed,
            /** Puede cambiar precios y dar descuentos (`salud_billing|editar`). */
            boolean canEditPrices,
            /** Saldo a favor (anticipo) de los pacientes de estas citas que lo tienen (107). */
            List<PatientCredit> credits,
            /** La empresa quiere que la Caja proponga aplicarlo. */
            boolean applyCreditDefault) {}

    /** El saldo a favor de un paciente. */
    @Serdeable
    public record PatientCredit(Long patientId, String patientName, BigDecimal balance) {}

    // ── Cobro ────────────────────────────────────────────────────────────

    /** Un servicio extra hecho en la cita: un producto que no lleva existencias. */
    @Serdeable
    public record ExtraRequest(@NotNull Long productId, @NotNull BigDecimal quantity, @Nullable BigDecimal unitPrice) {}

    @Serdeable
    public record AppointmentCharge(
            @NotNull Long appointmentId,
            /** Precio de la consulta; sin valor, el del tipo de cita. */
            @Nullable BigDecimal price,
            @Nullable BigDecimal discount,
            /** Paquete que cubre la consulta. */
            @Nullable Long patientPackageId,
            @Nullable @Valid List<ExtraRequest> extras) {}

    @Serdeable
    public record GroupChargeRequest(
            @NotEmpty @Size(max = 20) @Valid List<AppointmentCharge> appointments,
            /** Cliente al que se factura; sin valor, el que sugiere la cuenta. */
            @Nullable Long billToClientId,
            /** Facturar a consumidor final (CF). */
            @Nullable Boolean finalConsumer,
            @Nullable String paymentMethod,
            @Nullable @Size(max = 300) String notes,
            /** Pago dividido (fase 2c): varias formas que suman lo que se factura. Sin valor, todo con `paymentMethod`. */
            @Nullable @Valid List<SaleDtos.PaymentRequest> payments,
            /**
             * Saldo a favor que se aplica (107). Se factura solo el resto: las
             * formas de pago suman el total menos esto.
             */
            @Nullable BigDecimal creditAmount) {}

    @Serdeable
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record GroupResult(
            Long groupId,
            @Nullable Long saleId,
            @Nullable String saleNumber,
            BigDecimal total,
            String billToName,
            @Nullable String paymentMethod,
            List<CajaDtos.ChargeView> charges,
            /** Las formas de pago, si se dividió. */
            List<SaleDtos.PaymentResponse> payments,
            /** Lo pagado con saldo a favor; el total es la factura más esto. */
            BigDecimal creditApplied) {}
}
