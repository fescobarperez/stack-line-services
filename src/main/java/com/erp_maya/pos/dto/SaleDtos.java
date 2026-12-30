package com.erp_maya.pos.dto;

import io.micronaut.core.annotation.Creator;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class SaleDtos {

    private SaleDtos() {}

    @Serdeable
    /**
     * `productId` o `concept`: uno de los dos. Sin producto es un renglón de
     * servicio —anticipo, avance de proyecto, mano de obra— que no toca bodega.
     */
    public record ItemRequest(Long productId, String concept, @NotNull BigDecimal quantity,
                              @NotNull BigDecimal unitPrice, BigDecimal discount,
                              String discountSource, Long promotionId,
                              /** En cuál de sus otras unidades se vende (una caja, un quintal). Nulo = en la del producto. */
                              @Nullable Long saleUnitId) {

        @Creator
        public ItemRequest {}

        /** En la unidad del producto. */
        public ItemRequest(Long productId, String concept, BigDecimal quantity, BigDecimal unitPrice, BigDecimal discount,
                           String discountSource, Long promotionId) {
            this(productId, concept, quantity, unitPrice, discount, discountSource, promotionId, null);
        }
    }

    @Serdeable
    /**
     * `cashRegisterId` es opcional solo para una venta a crédito: esa no mueve
     * dinero, así que no pertenece a ningún arqueo. Una venta de contado sin
     * turno se rechaza — sería la puerta de atrás al control de cajas.
     */
    public record Request(String docNumber, String docType, String series, Long relatedSaleId,
                          String reason, Long clientId, Long branchId, Long userId,
                          Long cashRegisterId, String paymentMethod, String status,
                          Boolean credit, BigDecimal discountTotal, Long authorizationId,
                          Long projectId, @NotEmpty @Valid List<ItemRequest> items,
                          /**
                           * Pago dividido (103): varias formas que suman el total. Sin
                           * valor, toda la venta se pagó con `paymentMethod`, como siempre.
                           */
                          @Nullable @Valid List<PaymentRequest> payments,
                          /** Puntos de Fidelización que el cliente canjea. Cuánto valen lo decide el servidor. */
                          @Nullable Integer loyaltyPoints,
                          /** La autorización para pasar el límite de crédito; `authorizationId` es la del descuento o del proyecto. */
                          @Nullable Long creditAuthorizationId,
                          /** La autorización para vender más de lo que hay, si la caja la pide. */
                          @Nullable Long stockAuthorizationId) {

        @Creator
        public Request {}

        /** Sin pago dividido, puntos ni las autorizaciones de crédito y de existencia. */
        public Request(String docNumber, String docType, String series, Long relatedSaleId,
                       String reason, Long clientId, Long branchId, Long userId,
                       Long cashRegisterId, String paymentMethod, String status,
                       Boolean credit, BigDecimal discountTotal, Long authorizationId,
                       Long projectId, List<ItemRequest> items) {
            this(docNumber, docType, series, relatedSaleId, reason, clientId, branchId, userId, cashRegisterId,
                    paymentMethod, status, credit, discountTotal, authorizationId, projectId, items, null, null, null, null);
        }
    }

    /** Una forma de pago: efectivo, tarjeta, transferencia o cheque, con su monto y referencia. */
    @Serdeable
    public record PaymentRequest(@NotBlank String method, @NotNull BigDecimal amount,
                                 @Nullable @Size(max = 60) String reference) {}

    @Serdeable
    public record PaymentResponse(String method, BigDecimal amount, @Nullable String reference) {}

    /** Quién recibió el impreso original. Vacío = lo recibió el cliente. */
    @Serdeable
    public record DeliverRequest(String deliveredTo) {}

    @Serdeable
    public record ItemResponse(Long id, Long productId, String productName, BigDecimal quantity,
                               BigDecimal unitPrice, BigDecimal discount, BigDecimal lineTotal,
                               /** En qué unidad se vendió y cuántas de la existencia traía. */
                               @Nullable Long saleUnitId, @Nullable String unit, BigDecimal unitFactor) {}

    @Serdeable
    public record Response(Long id, String docNumber, String docType, String series,
                           Long relatedSaleId, String reason, Long clientId, String clientName,
                           Long branchId, String branchName, Long userId, Long cashRegisterId,
                           Instant saleDate, String paymentMethod, BigDecimal subtotal, BigDecimal tax,
                           BigDecimal taxRate, BigDecimal total, BigDecimal signedTotal,
                           boolean credit, Long projectId,
                           Instant deliveredAt, String deliveredTo,
                           String status, List<ItemResponse> items,
                           Instant voidedAt, String voidReason,
                           /** Pago dividido; vacío si se pagó con una sola forma. */
                           List<PaymentResponse> payments,
                           /** Vencimiento de una venta al crédito. */
                           @Nullable LocalDate dueDate,
                           int loyaltyPointsEarned, int loyaltyPointsRedeemed,
                           /** «Serie-número» de la SAT, que es como la conoce el cliente. Nulo si no está certificada. */
                           @Nullable String fiscalNumber) {}

    /** Anular una venta: el motivo es obligatorio (auditoría y SAT). */
    @Serdeable
    public record VoidRequest(@NotBlank @jakarta.validation.constraints.Size(min = 5, max = 300) String reason) {}

    // ── Ticket de la venta (POS → Imprimir / Descargar PDF / Enviar) ─────

    /** Un renglón del ticket, ya con el nombre que se imprime. */
    @Serdeable
    public record TicketLine(String description, BigDecimal quantity, String unit,
                             BigDecimal unitPrice, BigDecimal discount, BigDecimal total,
                             /** De dónde viene el descuento: none, promo, manual o anticipo (saldo a favor aplicado). */
                             String discountSource,
                             /** El del producto; nulo si el renglón es un servicio escrito a mano. */
                             @Nullable String code) {}

    /** Una forma de pago de la venta, para el desglose del ticket (pago dividido). */
    @Serdeable
    public record TicketPayment(String method, BigDecimal amount, String reference) {}

    /** El DTE de la venta, si se certificó. */
    @Serdeable
    public record TicketFel(String dteType, String series, String number, String authorization,
                            Instant certifiedAt, String resolution,
                            /** autorizado · pendiente · rechazado · anulado. */
                            String status,
                            /** simulado · pruebas · produccion. */
                            String mode,
                            @Nullable String error, @Nullable String phrases,
                            @Nullable String certifierName, @Nullable String certifierNit) {}

    /**
     * Todo lo que lleva el ticket, con los datos reales de la venta: empresa y
     * NIT de la configuración, la sucursal, el cajero que la registró, el
     * cliente y el DTE. Antes el ticket de la pantalla los traía inventados.
     */
    @Serdeable
    public record Ticket(Long saleId, String docType, String docNumber, Instant saleDate,
                         String companyName, String legalName, String companyNit, String companyAddress,
                         String companyPhone,
                         String branchName, String cashier,
                         String clientName, String clientNit, String clientEmail,
                         List<TicketLine> lines, BigDecimal subtotal, BigDecimal discountTotal,
                         BigDecimal taxableBase, BigDecimal tax, BigDecimal taxRate, BigDecimal total,
                         String paymentMethod, boolean credit, TicketFel fel,
                         String status, Instant voidedAt, String voidReason,
                         /** Las formas de pago guardadas (103); vacío si se pagó todo con paymentMethod. */
                         List<TicketPayment> payments,
                         /** El documento que modifica una nota de crédito o de débito, y por qué. */
                         @Nullable String relatedDocNumber, @Nullable String reason,
                         /** Los puntos de la venta, si el cliente es miembro. */
                         @Nullable TicketLoyalty loyalty,
                         /** Solo en una venta al crédito. */
                         @Nullable TicketCredit onCredit) {}

    /**
     * La factura dibujada: `html` es una página completa, la misma que se imprime y de la que sale el PDF.
     *
     * @param paper en qué papel va ({@link com.erp_maya.invoice.InvoiceStyle}), para enmarcarla a su tamaño
     */
    @Serdeable
    public record Document(Ticket ticket, String html, String paper) {}

    /**
     * @param dueDate   cuándo vence; nulo si se emitió sin plazo
     * @param signature la firma el cliente: las que se hacen en la caja
     */
    @Serdeable
    public record TicketCredit(@Nullable LocalDate dueDate, boolean signature) {}

    /**
     * @param discount lo rebajado por los puntos canjeados; ya va dentro de discountTotal
     * @param balance  puntos que le quedan al cliente hoy
     */
    @Serdeable
    public record TicketLoyalty(int earned, int redeemed, BigDecimal discount, int balance) {}

    @Serdeable
    public record SendTicketRequest(@NotBlank @Email String to) {}
}
