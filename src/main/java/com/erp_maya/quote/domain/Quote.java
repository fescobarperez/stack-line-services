package com.erp_maya.quote.domain;

import com.erp_maya.partner.domain.Client;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** Cotización a cliente. client_id opcional + datos denormalizados para prospectos. */
@Entity
@Table(name = "quotes")
public class Quote {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "doc_number", nullable = false)
    private String docNumber;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "client_id")
    private Client client;

    @Column(name = "client_name")
    private String clientName;

    @Column(name = "client_nit")
    private String clientNit;

    @Column(name = "quote_date")
    private LocalDate quoteDate;

    @Column(name = "valid_until")
    private LocalDate validUntil;

    private BigDecimal subtotal = BigDecimal.ZERO;

    private BigDecimal tax = BigDecimal.ZERO;

    /** Tasa aplicada, congelada: si mañana cambia, este documento no. */
    @Column(name = "tax_rate", nullable = false)
    private BigDecimal taxRate = new BigDecimal("12");

    /** Precios, cargos y ganancia llevan el IVA dentro. Lo decide la empresa y se fija al crearla. */
    @Column(name = "prices_include_tax", nullable = false)
    private boolean pricesIncludeTax;

    /**
     * Ajustes de la empresa con los que se calculó el total, congelados como la
     * tasa. Null = salió al cliente antes de que se guardaran (migración 115).
     */
    @Column(name = "rounding_step")
    private BigDecimal roundingStep;

    @Column(name = "rounding_mode")
    private String roundingMode;

    @Column(name = "profit_base")
    private String profitBase;

    private BigDecimal total = BigDecimal.ZERO;

    /** Ganancia comercial explícita: fixed = monto, percent = % sobre costos operativos. */
    @Column(name = "profit_calc_type", nullable = false)
    private String profitCalcType = "fixed";

    @Column(name = "profit_value", nullable = false)
    private BigDecimal profitValue = BigDecimal.ZERO;

    @Column(name = "profit_amount", nullable = false)
    private BigDecimal profitAmount = BigDecimal.ZERO;

    private String status = "draft";

    /** Proyecto generado a partir de esta cotización, si se convirtió. */
    @Column(name = "project_id")
    private Long projectId;

    /** Ajuste de cierre sobre la base antes de IVA. Negativo = descuento. */
    @Column(name = "manual_adjustment", nullable = false)
    private BigDecimal manualAdjustment = BigDecimal.ZERO;

    /** 'single' = un monto; 'detailed' = partidas; 'percent' = % del subtotal. */
    @Column(name = "operating_expense_mode", nullable = false)
    private String operatingExpenseMode = "single";

    /** Porcentaje sobre el subtotal cuando el modo es 'percent'. */
    @Column(name = "operating_expense_pct", nullable = false)
    private BigDecimal operatingExpensePct = BigDecimal.ZERO;

    private String notes;

    /** Quien la creo: null = formulario del ERP, "agente" = asistente comercial. */
    @Column(name = "origin")
    private String origin;

    /** Canal de la conversacion que la origino (erp, whatsapp, api). */
    @Column(name = "channel")
    private String channel;

    /** Id publico de la conversacion en agents-services (cnv_...). */
    @Column(name = "conversation_ref")
    private String conversationRef;

    /** 'client' (cotización a cliente) | 'supplier' (RFQ a proveedor). */
    @Column(name = "party_type", nullable = false)
    private String partyType = "client";

    @Column(name = "client_email")
    private String clientEmail;

    @Column(name = "client_contact")
    private String clientContact;

    @Column(name = "supplier_name")
    private String supplierName;

    @Column(name = "supplier_nit")
    private String supplierNit;

    @Column(name = "supplier_email")
    private String supplierEmail;

    @Column(name = "supplier_contact")
    private String supplierContact;

    private LocalDate deadline;

    @Column(name = "lead_time")
    private String leadTime;

    @Column(name = "payment_terms")
    private String paymentTerms;

    @Column(name = "created_by")
    private String createdBy;

    /** Vendedor que abrió el prospecto; desde ahí el cliente ya no lo reabre. */
    @Column(name = "taken_by")
    private String takenBy;

    @Column(name = "taken_at")
    private Instant takenAt;

    /** Cuándo pasó a venta o a orden de compra; nulo si no está convertida. */
    @Column(name = "converted_at")
    private Instant convertedAt;

    /** Sube cada vez que pasa a 'enviada': la decisión del cliente es sobre UNA versión. */
    @Column(name = "sent_version", nullable = false)
    private int sentVersion;

    /** 'detailed' (precio por línea) o 'global' (solo el total al cliente). */
    @Column(name = "price_display", nullable = false)
    private String priceDisplay = "detailed";

    /** Dirección de entrega / instalación (sale en la tarjeta del cliente del PDF). */
    @Column(name = "delivery_address")
    private String deliveryAddress;

    @Column(name = "client_reason_code")
    private String clientReasonCode;

    @Column(name = "client_reason_note")
    private String clientReasonNote;

    @Column(name = "client_decided_at")
    private Instant clientDecidedAt;

    @OneToMany(mappedBy = "quote", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<QuoteItem> items = new ArrayList<>();

    @CreationTimestamp
    @Column(name = "created_at", updatable = false)
    private Instant createdAt;

    @UpdateTimestamp
    @Column(name = "updated_at")
    private Instant updatedAt;

    public void addItem(QuoteItem item) {
        item.setQuote(this);
        item.setCompanyId(this.companyId);
        this.items.add(item);
    }

    public Instant getUpdatedAt() { return updatedAt; }

    public String getDeliveryAddress() { return deliveryAddress; }
    public void setDeliveryAddress(String deliveryAddress) { this.deliveryAddress = deliveryAddress; }
    public String getPriceDisplay() { return priceDisplay; }
    public void setPriceDisplay(String priceDisplay) { this.priceDisplay = priceDisplay; }
    public int getSentVersion() { return sentVersion; }
    public void setSentVersion(int sentVersion) { this.sentVersion = sentVersion; }
    public String getClientReasonCode() { return clientReasonCode; }
    public void setClientReasonCode(String clientReasonCode) { this.clientReasonCode = clientReasonCode; }
    public String getClientReasonNote() { return clientReasonNote; }
    public void setClientReasonNote(String clientReasonNote) { this.clientReasonNote = clientReasonNote; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getClientDecidedAt() { return clientDecidedAt; }
    public void setClientDecidedAt(Instant clientDecidedAt) { this.clientDecidedAt = clientDecidedAt; }

    public String getTakenBy() { return takenBy; }
    public void setTakenBy(String takenBy) { this.takenBy = takenBy; }

    public Instant getTakenAt() { return takenAt; }
    public void setTakenAt(Instant takenAt) { this.takenAt = takenAt; }
    public Instant getConvertedAt() { return convertedAt; }
    public void setConvertedAt(Instant convertedAt) { this.convertedAt = convertedAt; }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public String getDocNumber() { return docNumber; }
    public void setDocNumber(String docNumber) { this.docNumber = docNumber; }

    public Client getClient() { return client; }
    public void setClient(Client client) { this.client = client; }

    public String getClientName() { return clientName; }
    public void setClientName(String clientName) { this.clientName = clientName; }

    public String getClientNit() { return clientNit; }
    public void setClientNit(String clientNit) { this.clientNit = clientNit; }

    public LocalDate getQuoteDate() { return quoteDate; }
    public void setQuoteDate(LocalDate quoteDate) { this.quoteDate = quoteDate; }

    public LocalDate getValidUntil() { return validUntil; }
    public void setValidUntil(LocalDate validUntil) { this.validUntil = validUntil; }

    public BigDecimal getSubtotal() { return subtotal; }
    public void setSubtotal(BigDecimal subtotal) { this.subtotal = subtotal; }

    public BigDecimal getTaxRate() { return taxRate; }
    public void setTaxRate(BigDecimal taxRate) { this.taxRate = taxRate; }

    public boolean isPricesIncludeTax() { return pricesIncludeTax; }
    public void setPricesIncludeTax(boolean pricesIncludeTax) { this.pricesIncludeTax = pricesIncludeTax; }
    public BigDecimal getRoundingStep() { return roundingStep; }
    public void setRoundingStep(BigDecimal roundingStep) { this.roundingStep = roundingStep; }
    public String getRoundingMode() { return roundingMode; }
    public void setRoundingMode(String roundingMode) { this.roundingMode = roundingMode; }
    public String getProfitBase() { return profitBase; }
    public void setProfitBase(String profitBase) { this.profitBase = profitBase; }
    public BigDecimal getTax() { return tax; }
    public void setTax(BigDecimal tax) { this.tax = tax; }

    public BigDecimal getTotal() { return total; }
    public void setTotal(BigDecimal total) { this.total = total; }

    public String getProfitCalcType() { return profitCalcType; }
    public void setProfitCalcType(String profitCalcType) { this.profitCalcType = profitCalcType; }
    public BigDecimal getProfitValue() { return profitValue; }
    public void setProfitValue(BigDecimal profitValue) { this.profitValue = profitValue; }
    public BigDecimal getProfitAmount() { return profitAmount; }
    public void setProfitAmount(BigDecimal profitAmount) { this.profitAmount = profitAmount; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }

    public Long getProjectId() { return projectId; }
    public void setProjectId(Long projectId) { this.projectId = projectId; }
    public BigDecimal getManualAdjustment() { return manualAdjustment; }
    public void setManualAdjustment(BigDecimal manualAdjustment) { this.manualAdjustment = manualAdjustment; }
    public BigDecimal getOperatingExpensePct() { return operatingExpensePct; }
    public void setOperatingExpensePct(BigDecimal operatingExpensePct) { this.operatingExpensePct = operatingExpensePct; }
    public String getOperatingExpenseMode() { return operatingExpenseMode; }
    public void setOperatingExpenseMode(String operatingExpenseMode) { this.operatingExpenseMode = operatingExpenseMode; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
    public String getOrigin() { return origin; }
    public void setOrigin(String origin) { this.origin = origin; }
    public String getChannel() { return channel; }
    public void setChannel(String channel) { this.channel = channel; }
    public String getConversationRef() { return conversationRef; }
    public void setConversationRef(String conversationRef) { this.conversationRef = conversationRef; }

    public List<QuoteItem> getItems() { return items; }
    public void setItems(List<QuoteItem> items) { this.items = items; }

    public String getPartyType() { return partyType; }
    public void setPartyType(String partyType) { this.partyType = partyType; }

    public String getClientEmail() { return clientEmail; }
    public void setClientEmail(String clientEmail) { this.clientEmail = clientEmail; }

    public String getClientContact() { return clientContact; }
    public void setClientContact(String clientContact) { this.clientContact = clientContact; }

    public String getSupplierName() { return supplierName; }
    public void setSupplierName(String supplierName) { this.supplierName = supplierName; }

    public String getSupplierNit() { return supplierNit; }
    public void setSupplierNit(String supplierNit) { this.supplierNit = supplierNit; }

    public String getSupplierEmail() { return supplierEmail; }
    public void setSupplierEmail(String supplierEmail) { this.supplierEmail = supplierEmail; }

    public String getSupplierContact() { return supplierContact; }
    public void setSupplierContact(String supplierContact) { this.supplierContact = supplierContact; }

    public LocalDate getDeadline() { return deadline; }
    public void setDeadline(LocalDate deadline) { this.deadline = deadline; }

    public String getLeadTime() { return leadTime; }
    public void setLeadTime(String leadTime) { this.leadTime = leadTime; }

    public String getPaymentTerms() { return paymentTerms; }
    public void setPaymentTerms(String paymentTerms) { this.paymentTerms = paymentTerms; }

    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }
}
