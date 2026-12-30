package com.erp_maya.quote.dto;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class QuoteDtos {

    private QuoteDtos() {}

    /**
     * Renglón. productId opcional: si no viene, se usa itemName (texto libre).
     * unitPrice nulo con productId = el que ese cliente pagaría en la caja (su lista y la cantidad).
     */
    @Serdeable
    public record ItemRequest(Long productId, String itemName, String uom,
                              @NotNull BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount,
                              /** Medida pedida; sin ella, la del catálogo. */
                              Dimensions dimensions,
                              /** Con precio global, si la línea sale en el PDF (sí por defecto). */
                              Boolean showToClient) {}

    /**
     * Alto × ancho × profundidad. En una línea es la medida que pide el
     * cliente; cualquiera puede venir vacía (un panel no tiene profundidad).
     */
    @Serdeable
    public record Dimensions(BigDecimal height, BigDecimal width, BigDecimal depth) {
        public boolean vacia() { return height == null && width == null && depth == null; }
    }

    @Serdeable
    public record Request(String docNumber, String partyType,
                          Long projectId,
                          Long clientId, String clientName, String clientNit, String clientEmail, String clientContact,
                          String supplierName, String supplierNit, String supplierEmail, String supplierContact,
                          LocalDate quoteDate, LocalDate validUntil, LocalDate deadline,
                          String leadTime, String paymentTerms, String createdBy, String notes,
                          String profitCalcType, BigDecimal profitValue,
                          @NotEmpty @Valid List<ItemRequest> items,
                          // Solo el asistente los manda; con origin="agente" nace como 'prospecto'.
                          String origin, String channel, String conversationRef,
                          /** 'detailed' | 'global'; sin él, el de la empresa (quotes.price_display). */
                          String priceDisplay,
                          /** Dirección de entrega / instalación. */
                          String deliveryAddress) {}

    @Serdeable
    /**
     * Renglón a conservar (id) o nuevo (id nulo, con productId o description).
     * Los que no vengan se eliminan. unitPrice nulo = el que ese cliente pagaría en la caja con esa
     * cantidad; si alguien ya lo había cambiado a mano, se conserva.
     */
    public record UpdateItemRequest(Long id, String description,
                                    @NotNull BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount,
                                    Long productId, String uom,
                                    /** null = se conservan las que tiene (o las del catálogo si es nueva). */
                                    Dimensions dimensions,
                                    /** null = se conserva (sí si es nueva). */
                                    Boolean showToClient) {}

    @Serdeable
    public record UpdateRequest(LocalDate validUntil, String notes,
                                String profitCalcType, BigDecimal profitValue,
                                @NotEmpty @Valid List<UpdateItemRequest> items,
                                /** null = se conserva la presentación que tiene. */
                                String priceDisplay,
                                /** null = se conserva; vacía = se borra. */
                                String deliveryAddress) {}

    @Serdeable
    public record ItemResponse(Long id, Long productId, String productName, String uom, BigDecimal quantity,
                               BigDecimal unitPrice, BigDecimal discount, BigDecimal lineTotal,
                               /** Medida pedida, la del catálogo al cotizar y su unidad. */
                               Dimensions dimensions, Dimensions baseDimensions, String dimensionUnit,
                               /** La pedida difiere de la del catálogo. */
                               boolean customSize,
                               boolean showToClient,
                               /** null · 'calculated' (precio por medida) · 'review' (lo cotiza el asesor) · 'template'. */
                               String sizePricing,
                               String description,
                               /** Plantilla con la que se calculó y su configuración (JSON); null = línea normal. */
                               Long templateId, String templateConfig) {}

    @Serdeable
    public record HistoryEntry(Long id, String action, String actor, Instant timestamp) {}

    @Serdeable
    public record Response(Long id, String docNumber, String partyType,
                           Long clientId, String clientName, String clientNit, String clientEmail, String clientContact,
                           String supplierName, String supplierNit, String supplierEmail, String supplierContact,
                           LocalDate quoteDate, LocalDate validUntil, LocalDate deadline,
                           String leadTime, String paymentTerms, String createdBy,
                           Long projectId,
                           BigDecimal subtotal, BigDecimal tax, BigDecimal taxRate,
                           String profitCalcType, BigDecimal profitValue, BigDecimal profitAmount,
                           BigDecimal total, String status, String notes,
                           List<ItemResponse> items, List<HistoryEntry> history,
                           String origin, String channel, String conversationRef,
                           String takenBy, Instant takenAt,
                           int sentVersion, String clientReasonCode, String clientReasonNote,
                           String priceDisplay, String deliveryAddress,
                           /** Cuándo pasó a venta o a orden de compra; null si no está convertida. */
                           Instant convertedAt,
                           /** Los precios llevan el IVA dentro: las líneas suman el total, no el subtotal. */
                           boolean pricesIncludeTax) {}

    /** Resumen para el asistente: en qué va cada cotización del cliente. */
    @Serdeable
    public record ClientQuoteSummary(Long id, String docNumber, String status, BigDecimal total,
                                     boolean taken, LocalDate quoteDate, Instant updatedAt,
                                     int sentVersion, LocalDate validUntil) {}

    /** Aviso «cotización enviada» para el cliente que la pidió por WhatsApp. */
    @Serdeable
    public record QuoteSentPayload(Long quoteId, String docNumber, String clientName, String total, String pdfPath,
                                   /** La versión enviada: va en los botones de decisión. */
                                   int version,
                                   /** Reenvío manual de la misma versión (el texto lo dice). */
                                   boolean resend,
                                   /** Vigencia (yyyy-MM-dd) para el pie del mensaje con botones. */
                                   String validUntil) {}

    /**
     * Decisión del cliente (la registra el asistente). {@code version} es la
     * que vio: si ya hay otra, se rechaza. El motivo de rechazo es opcional.
     */
    @Serdeable
    public record ClientDecisionRequest(@NotNull Integer version, String reasonCode, String note, String actor) {}

    /** Motivo de rechazo que el cliente da después de rechazar (opcional). */
    @Serdeable
    public record ClientReasonRequest(String reasonCode, String note) {}

    /** Motivo de rechazo del cliente (catálogo fijo). */
    @Serdeable
    public record ClientReason(String code, String label) {}

    /** Quién hace la operación (el vendedor, o el asistente). */
    @Serdeable
    public record ActorRequest(String actor) {}

    /** Cambio de estado (enviar/aprobar/rechazar/convertir). */
    @Serdeable
    public record StatusRequest(@NotNull String status, String note, String actor) {}

    /** Una anotación en la bitácora sin cambiar el estado (p. ej. "Enviada por WhatsApp"). */
    @Serdeable
    public record NoteRequest(@NotNull String note, String actor) {}
}
