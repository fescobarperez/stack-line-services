package com.erp_maya.receivable.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/**
 * Lo que un cliente adelantó sin deber nada (+) o lo que de eso se usó en una factura
 * (−). La suma es lo que hay en «Anticipos de clientes» (ver la 143).
 */
@Entity
@Table(name = "client_advances")
public class ClientAdvance {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "client_id", nullable = false)
    private Long clientId;

    /** El de un proyecto solo se usa en las facturas de ese proyecto. */
    @Column(name = "project_id")
    private Long projectId;

    @Column(name = "payment_id")
    private Long paymentId;

    @Column(name = "sale_id")
    private Long saleId;

    @Column(nullable = false)
    private BigDecimal amount;

    protected ClientAdvance() {}

    public ClientAdvance(Long companyId, Long clientId, Long projectId, Long paymentId, Long saleId, BigDecimal amount) {
        this.companyId = companyId;
        this.clientId = clientId;
        this.projectId = projectId;
        this.paymentId = paymentId;
        this.saleId = saleId;
        this.amount = amount;
    }

    public Long getId() { return id; }
    public Long getCompanyId() { return companyId; }
    public Long getClientId() { return clientId; }
    public Long getProjectId() { return projectId; }
    public Long getPaymentId() { return paymentId; }
    public Long getSaleId() { return saleId; }
    public BigDecimal getAmount() { return amount; }
}
