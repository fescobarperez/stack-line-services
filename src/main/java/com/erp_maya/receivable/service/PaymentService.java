package com.erp_maya.receivable.service;

import com.erp_maya.accounting.service.CashAccountService;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.bank.domain.BankMovement;
import com.erp_maya.bank.dto.BankDtos;
import com.erp_maya.bank.service.BankService;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.receivable.domain.Payment;
import com.erp_maya.receivable.dto.PaymentDtos;
import com.erp_maya.receivable.repository.PaymentRepository;
import com.erp_maya.sequence.service.DocumentSequenceService;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Singleton
public class PaymentService {

    /**
     * Métodos en los que el dinero entra a un banco y por tanto exigen cuenta.
     * Efectivo y tarjeta quedan fuera: el efectivo va a la caja y la tarjeta
     * liquida después, con comisión, por una vía que este cobro no conoce.
     */
    private static final Set<String> BANK_METHODS = Set.of("transferencia", "deposito", "depósito");

    private final PaymentRepository payments;
    private final ClientRepository clients;
    private final SaleRepository sales;
    private final DocumentSequenceService sequences;
    private final BankService banks;
    private final CashAccountService cash;
    private final PostingService posting;
    private final ClientAdvanceService advances;
    private final TenantContext tenant;

    public PaymentService(PaymentRepository payments, ClientRepository clients,
                          SaleRepository sales, DocumentSequenceService sequences,
                          BankService banks, CashAccountService cash, PostingService posting,
                          ClientAdvanceService advances, TenantContext tenant) {
        this.advances = advances;
        this.cash = cash;
        this.posting = posting;
        this.sequences = sequences;
        this.banks = banks;
        this.payments = payments;
        this.clients = clients;
        this.sales = sales;
        this.tenant = tenant;
    }

    @Transactional
    public Page<PaymentDtos.Response> list(Long clientId, Pageable pageable) {
        Long companyId = tenant.getCompanyId();
        if (clientId != null) {
            List<Payment> rows = payments.findByCompanyIdAndClientId(companyId, clientId);
            return Page.of(rows.stream().map(PaymentService::toResponse).toList(), pageable, (long) rows.size());
        }
        return payments.findByCompanyIdOrderByPaymentDateDescAndIdDesc(companyId, pageable)
                .map(PaymentService::toResponse);
    }

    @Transactional
    public PaymentDtos.Response get(Long id) {
        return toResponse(payments.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Pago " + id + " no encontrado")));
    }

    /** Cuentas de banco activas y, para el efectivo, las de caja de ese caso de uso. */
    @Transactional
    public PaymentDtos.Destinations destinations(PostingCase useCase) {
        return new PaymentDtos.Destinations(
                banks.list().stream().filter(b -> b.status() == null || "active".equals(b.status()))
                        .map(b -> new PaymentDtos.Destination(b.id(), null, nombreDeBanco(b), banks.foreignCurrency(b.currency()))).toList(),
                cash.list(useCase).stream()
                        .map(a -> new PaymentDtos.Destination(a.getId(), a.getCode(), a.getName(), null)).toList());
    }

    private static String nombreDeBanco(BankDtos.AccountResponse b) {
        String banco = b.bankName() != null && !b.bankName().isBlank() ? b.bankName() : b.accountCode();
        String numero = b.accountNumber() != null && !b.accountNumber().isBlank() ? b.accountNumber() : b.alias();
        return banco + (numero == null || numero.isBlank() ? "" : " · " + numero) + " (" + b.currency() + ")";
    }

    @Transactional
    public PaymentDtos.Response create(PaymentDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        Client client = clients.findByIdAndCompanyId(req.clientId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente " + req.clientId() + " no encontrado"));

        Payment p = new Payment();
        p.setCompanyId(companyId);
        p.setClient(client);
        p.setAmount(req.amount());
        p.setPaymentDate(req.paymentDate() != null ? req.paymentDate() : LocalDate.now());
        p.setMethod(req.method());
        p.setReference(req.reference());
        p.setNotes(req.notes());
        if (req.saleId() != null) {
            sales.findByIdAndCompanyId(req.saleId(), companyId).ifPresent(p::setSale);
        }
        p.setProjectId(req.projectId());
        p.setQuoteId(req.quoteId());

        // Sin cuenta, una transferencia entra en cuentas por cobrar pero no
        // aparece en ningún banco, y la conciliación no cuadra nunca.
        String method = req.method() != null ? req.method().trim().toLowerCase() : "";
        boolean needsBank = BANK_METHODS.contains(method);
        if (needsBank && req.bankAccountId() == null) {
            throw new IllegalStateException(
                    "Un cobro por " + method + " necesita la cuenta bancaria a la que entró el dinero.");
        }
        p.setBankAccountId(req.bankAccountId());

        // Lo que paga sin deberlo no baja sus cuentas por cobrar: es un anticipo.
        BigDecimal anticipo = p.getSale() != null ? BigDecimal.ZERO
                : advances.anticipoDe(client.getId(), p.getProjectId(), p.getAmount());

        // El recibo es el papel que se le entrega al cliente por este abono.
        // Se numera dentro de la misma transacción: si el cobro falla, el
        // correlativo se devuelve con el rollback y no queda un hueco.
        p.setReceiptNumber(sequences.next("RECIBO", "A"));
        Payment saved = payments.save(p);

        // El movimiento bancario es consecuencia del cobro, no un registro
        // paralelo: se crea aquí para que nadie tenga que acordarse de
        // anotarlo aparte, que es como los dos saldos terminan discrepando.
        if (needsBank) {
            var mov = banks.addMovement(req.bankAccountId(), new BankDtos.MovementRequest(
                    banks.amountFor(req.bankAccountId(), req.amount(), req.bankAmount()), BankMovement.DEPOSITO,
                    "Cobro " + saved.getReceiptNumber() + " · " + client.getName(),
                    req.reference() != null && !req.reference().isBlank()
                            ? req.reference() : saved.getReceiptNumber(),
                    saved.getPaymentDate()));
            saved.setBankMovementId(mov.id());
            payments.update(saved);
        }

        contabilizar(saved, client.getName(), req.cashAccountId(), anticipo);

        // Antes aquí se restaba `client.balance`. Ya no: el saldo se deriva en
        // v_client_balance (046). Mantener además un contador era tener dos
        // definiciones de cuentas por cobrar que se contradecían — el contador
        // solo bajaba, porque nadie lo subía al facturar.
        return toResponse(saved);
    }

    /**
     * Lleva el cobro al libro mayor.
     *
     *   Caja o Bancos   débito   el monto
     *   Clientes                 crédito lo que debía
     *   Anticipos de clientes    crédito lo que pagó sin deberlo, en su propia partida
     *
     * Es lo que pediste cuando hablamos de contabilidad: el cobro genera su
     * propio asiento, parcial o total, en vez de esperar a que la factura se
     * salde. Sin IVA: ese ya lo devengó la factura al emitirse, y volver a
     * registrarlo aquí lo pagaría dos veces.
     */
    private void contabilizar(Payment p, String clientName, Long cashAccountId, BigDecimal anticipo) {
        if (p.getAmount() == null || p.getAmount().signum() == 0) return;

        String ref = p.getReceiptNumber();
        String desc = "Cobro " + ref + " · " + clientName;

        // La cuenta del documento: a dónde entró el dinero. Por banco, la
        // cuenta contable de esa cuenta bancaria; en caja o cheque (el cheque
        // está en la gaveta hasta que alguien lo deposite), la caja que el
        // usuario eligió, o la de respaldo de la plantilla si no eligió ninguna.
        if (p.getBankAccountId() == null) cash.require(PostingCase.CXC_COBRO, cashAccountId);
        Long documentAccountId = p.getBankAccountId() != null
                ? banks.glAccountFor(p.getBankAccountId())
                : cashAccountId;

        BigDecimal cobrado = p.getAmount().subtract(anticipo);
        if (cobrado.signum() != 0) {
            posting.postCase(PostingCase.CXC_COBRO, "payment", p.getId(), p.getPaymentDate(), desc, ref, clientName,
                    Map.of("monto", cobrado), documentAccountId, null);
        }
        advances.recibir(p, anticipo, "Anticipo " + ref + " · " + clientName, clientName, documentAccountId);
    }

    /**
     * Deja constancia de que el recibo se imprimió. No bloquea reimprimir —a
     * veces se atasca el papel— pero conserva la primera vez, que es la que
     * importa para saber si el cliente ya tiene el suyo.
     */
    @Transactional
    public PaymentDtos.Response markPrinted(Long id) {
        Payment p = payments.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Pago " + id + " no encontrado"));
        if (p.getReceiptPrintedAt() == null) {
            p.setReceiptPrintedAt(java.time.Instant.now());
            payments.update(p);
        }
        return toResponse(p);
    }

    private static PaymentDtos.Response toResponse(Payment p) {
        return new PaymentDtos.Response(p.getId(),
                p.getClient() != null ? p.getClient().getId() : null,
                p.getClient() != null ? p.getClient().getName() : null,
                p.getSale() != null ? p.getSale().getId() : null,
                p.getProjectId(),
                p.getAmount(), p.getPaymentDate(), p.getMethod(), p.getReference(), p.getNotes(),
                p.getReceiptNumber(), p.getReceiptPrintedAt(),
                p.getBankAccountId(), p.getBankMovementId(), p.getQuoteId());
    }
}
