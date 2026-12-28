package com.erp_maya.receivable.service;

import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.common.TenantContext;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.receivable.domain.ClientAdvance;
import com.erp_maya.receivable.domain.Payment;
import com.erp_maya.receivable.repository.ClientAdvanceRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * El anticipo de un cliente, de cuando entra a cuando se factura.
 *
 * Lo que alguien paga sin deber nada no baja sus cuentas por cobrar: se le debe a él.
 * Va a «Anticipos de clientes» y, al emitirle una factura al crédito, la parte que
 * alcance pasa a «Clientes». El de un proyecto solo se usa en facturas del proyecto.
 *
 * Los cobros de antes de la 143 quedaron en «Clientes» y ahí se compensan solos: aquí
 * no figuran, así que ninguna factura los vuelve a usar.
 */
@Singleton
public class ClientAdvanceService {

    private final ClientAdvanceRepository advances;
    private final ClientBalanceRepository balances;
    private final SaleRepository sales;
    private final PaymentRepository payments;
    private final PostingService posting;
    private final TenantContext tenant;

    public ClientAdvanceService(ClientAdvanceRepository advances, ClientBalanceRepository balances,
                                SaleRepository sales, PaymentRepository payments,
                                PostingService posting, TenantContext tenant) {
        this.advances = advances;
        this.balances = balances;
        this.sales = sales;
        this.payments = payments;
        this.posting = posting;
        this.tenant = tenant;
    }

    /**
     * Cuánto de un cobro sin factura es anticipo: lo que pasa de lo que el cliente debe
     * (del proyecto, si el cobro es de uno). Se pregunta antes de guardar el cobro.
     */
    @Transactional
    public BigDecimal anticipoDe(Long clientId, @Nullable Long projectId, BigDecimal monto) {
        Long companyId = tenant.getCompanyId();
        advances.lockClient(companyId, clientId);
        List<ClientAdvance> suyos = advances.findByCompanyIdAndClientId(companyId, clientId);
        // Lo que hay en «Clientes»: su saldo, sin descontar los anticipos que están aparte.
        BigDecimal debe = balances.findById(clientId).map(b -> b.getBalance()).orElse(BigDecimal.ZERO).add(suma(suyos));
        if (projectId != null) {
            // El abono de un proyecto no paga lo que el cliente debe de otra cosa.
            debe = debe.min(sales.creditForProject(companyId, projectId)
                    .subtract(payments.paidForProject(companyId, projectId)).add(saldo(suyos, projectId)));
        }
        return excedente(monto, debe);
    }

    /** Lo que pasa de la deuda. Sin deuda, o con saldo a favor, es todo. */
    static BigDecimal excedente(BigDecimal monto, BigDecimal debe) {
        return monto.subtract(debe.max(BigDecimal.ZERO)).max(BigDecimal.ZERO);
    }

    /** Anota el anticipo que dejó un cobro y su partida. */
    @Transactional
    public void recibir(Payment p, BigDecimal monto, String descripcion, String cliente, @Nullable Long cuentaDelDinero) {
        if (monto.signum() <= 0) return;
        advances.save(new ClientAdvance(tenant.getCompanyId(), p.getClient().getId(), p.getProjectId(), p.getId(), null, monto));
        posting.postCase(PostingCase.CXC_ANTICIPO, "payment_advance", p.getId(), p.getPaymentDate(), descripcion,
                p.getReceiptNumber(), cliente, Map.of("monto", monto), cuentaDelDinero, null);
    }

    /** Al emitir una factura al crédito: usa primero los anticipos de su proyecto y luego los que no son de ninguno. */
    @Transactional
    public void aplicar(Sale s) {
        if (!s.isCredit() || s.getClient() == null || s.getTotal() == null || s.getTotal().signum() <= 0) return;
        Long companyId = tenant.getCompanyId();
        Long clientId = s.getClient().getId();
        advances.lockClient(companyId, clientId);
        List<ClientAdvance> suyos = List.copyOf(advances.findByCompanyIdAndClientId(companyId, clientId));
        BigDecimal usado = BigDecimal.ZERO;
        if (s.getProjectId() != null) usado = usar(s, clientId, s.getProjectId(), saldo(suyos, s.getProjectId()), s.getTotal());
        usado = usado.add(usar(s, clientId, null, saldo(suyos, null), s.getTotal().subtract(usado)));
        asentar(s, usado, "advance_applied", "Anticipo aplicado a ");
    }

    private BigDecimal usar(Sale s, Long clientId, @Nullable Long projectId, BigDecimal hay, BigDecimal falta) {
        BigDecimal monto = hay.min(falta);
        if (monto.signum() <= 0) return BigDecimal.ZERO;
        advances.save(new ClientAdvance(tenant.getCompanyId(), clientId, projectId, null, s.getId(), monto.negate()));
        return monto;
    }

    /** Al anular la factura, el anticipo que había usado vuelve a estar disponible. */
    @Transactional
    public void liberar(Sale s) {
        BigDecimal total = BigDecimal.ZERO;
        for (ClientAdvance a : List.copyOf(advances.findByCompanyIdAndSaleId(tenant.getCompanyId(), s.getId()))) {
            advances.save(new ClientAdvance(a.getCompanyId(), a.getClientId(), a.getProjectId(), null, s.getId(), a.getAmount().negate()));
            total = total.add(a.getAmount());
        }
        asentar(s, total, "advance_released", "Anticipo que vuelve a quedar disponible al anular ");
    }

    private void asentar(Sale s, BigDecimal monto, String origen, String texto) {
        if (monto.signum() == 0) return;
        posting.postCase(PostingCase.CXC_ANTICIPO_APLICADO, origen, s.getId(), LocalDate.now(), texto + s.getDocNumber(),
                s.getDocNumber(), s.getClient() == null ? null : s.getClient().getName(), Map.of("monto", monto), null, null);
    }

    /** Cuánto de una factura se cubrió con anticipos. */
    @Transactional
    public BigDecimal aplicadoA(Long saleId) {
        return suma(advances.findByCompanyIdAndSaleId(tenant.getCompanyId(), saleId)).negate();
    }

    private static BigDecimal saldo(List<ClientAdvance> suyos, @Nullable Long projectId) {
        return suma(suyos.stream().filter(a -> Objects.equals(a.getProjectId(), projectId)).toList());
    }

    private static BigDecimal suma(List<ClientAdvance> filas) {
        return filas.stream().map(ClientAdvance::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
