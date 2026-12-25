package com.erp_maya.payable.service;

import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.service.CashAccountService;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.bank.domain.BankMovement;
import com.erp_maya.bank.dto.BankDtos;
import com.erp_maya.bank.service.BankService;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.project.domain.ProjectCost;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.partner.domain.Supplier;
import com.erp_maya.partner.repository.SupplierRepository;
import com.erp_maya.payable.domain.PurchaseInvoice;
import com.erp_maya.payable.domain.SupplierPayment;
import com.erp_maya.payable.dto.OrderBalance;
import com.erp_maya.payable.dto.PayableDtos;
import com.erp_maya.payable.repository.PurchaseInvoiceRepository;
import com.erp_maya.payable.repository.SupplierPaymentRepository;
import com.erp_maya.purchasing.domain.PurchaseOrder;
import com.erp_maya.purchasing.repository.PurchaseOrderRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import com.erp_maya.settings.service.TaxService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Singleton
public class PayableService {

    /** Medios que salen de una cuenta bancaria. El cheque también: aquí lo gira la empresa. */
    private static final Set<String> CON_BANCO = Set.of("transferencia", "deposito", "depósito", "cheque");
    private static final String TARJETA = "tarjeta";
    /** El banco de respaldo cuando la cuenta bancaria no tiene su cuenta contable. */
    private static final String BANCO = "posting.bank";

    private final PurchaseInvoiceRepository invoices;
    private final SupplierPaymentRepository paymentsRepo;
    private final SupplierRepository suppliers;
    private final PurchaseOrderRepository orders;
    private final ProjectRepositories.Projects projects;
    private final ProjectRepositories.Costs projectCosts;
    private final AccountRepository accounts;
    private final CompanySettingRepository settings;
    private final TaxService taxes;
    private final BankService banks;
    private final CashAccountService cash;
    private final PostingService posting;
    private final TenantContext tenant;

    public PayableService(PurchaseInvoiceRepository invoices, SupplierPaymentRepository paymentsRepo,
                          SupplierRepository suppliers, PurchaseOrderRepository orders, TenantContext tenant,
                          ProjectRepositories.Projects projects,
                          ProjectRepositories.Costs projectCosts, AccountRepository accounts,
                          CompanySettingRepository settings, TaxService taxes, BankService banks,
                          CashAccountService cash,
                          PostingService posting) {
        this.invoices = invoices;
        this.paymentsRepo = paymentsRepo;
        this.suppliers = suppliers;
        this.orders = orders;
        this.projects = projects;
        this.projectCosts = projectCosts;
        this.accounts = accounts;
        this.settings = settings;
        this.taxes = taxes;
        this.banks = banks;
        this.cash = cash;
        this.posting = posting;
        this.tenant = tenant;
    }

    // ── Facturas de proveedor ─────────────────────────────────────────────
    @Transactional
    public Page<PayableDtos.InvoiceResponse> listInvoices(Pageable pageable) {
        return invoices.findByCompanyIdOrderByInvoiceDateDescAndIdDesc(tenant.getCompanyId(), pageable)
                .map(PayableService::toInvoice);
    }

    /** Lo que necesita la captura de una factura. */
    @Transactional
    public PayableDtos.InvoiceForm invoiceForm() {
        Long companyId = tenant.getCompanyId();
        List<PayableDtos.PendingOrder> ordenes = invoices.orderBalances(companyId, null).stream()
                .filter(o -> o.pending().signum() > 0)
                .map(o -> new PayableDtos.PendingOrder(o.id(), o.docNumber(), o.supplierId(), o.supplierName(),
                        o.projectId(), o.orderDate(), o.pending()))
                .toList();
        // Todo lo que no es balance ni ingreso: costos y gastos, tengan el código que tengan.
        List<PayableDtos.ExpenseAccount> gastos = accounts.findByCompanyIdOrderByCode(companyId).stream()
                .filter(a -> Boolean.TRUE.equals(a.getAllowsEntries()) && !Boolean.FALSE.equals(a.getActive())
                        && "debit".equals(a.getNormalBalance()) && !a.getCode().matches("[1-4].*"))
                .map(a -> new PayableDtos.ExpenseAccount(a.getId(), a.getCode(), a.getName()))
                .toList();
        return new PayableDtos.InvoiceForm(taxes.rate(), recuperaIva(), ordenes, gastos);
    }

    /** Lo que trae una factura registrada con sus renglones (PurchaseRegistrationService). */
    public record Breakdown(BigDecimal subtotal, BigDecimal taxTotal, BigDecimal recoverable,
                            @Nullable String taxesJson, @Nullable String felAuthorization) {}

    /** Captura a mano: del IVA que trae se recupera lo que la empresa tenga configurado. */
    @Transactional
    public PayableDtos.InvoiceResponse createInvoice(PayableDtos.InvoiceRequest req) {
        BigDecimal iva = req.taxAmount() == null ? BigDecimal.ZERO : req.taxAmount();
        if (iva.signum() < 0 || iva.compareTo(req.amount()) >= 0) {
            throw new IllegalStateException("El IVA no puede ser negativo ni igual o mayor que el total de la factura.");
        }
        return createInvoice(req, new Breakdown(req.taxAmount() == null ? null : req.amount().subtract(iva),
                req.taxAmount(), recuperaIva() ? iva : BigDecimal.ZERO, null, null));
    }

    @Transactional
    public PayableDtos.InvoiceResponse createInvoice(PayableDtos.InvoiceRequest req, Breakdown detalle) {
        Long companyId = tenant.getCompanyId();
        Supplier supplier = suppliers.findByIdAndCompanyId(req.supplierId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor " + req.supplierId() + " no encontrado"));
        if (req.amount().signum() <= 0) {
            throw new IllegalStateException("El total de la factura debe ser mayor que cero.");
        }
        String numero = req.docNumber() != null && !req.docNumber().isBlank()
                ? req.docNumber().trim() : "FP-" + Instant.now().toEpochMilli();
        if (invoices.findByCompanyIdAndSupplierIdAndDocNumber(companyId, supplier.getId(), numero).isPresent()) {
            throw new IllegalStateException("La factura " + numero + " de " + supplier.getName() + " ya está registrada.");
        }

        PurchaseInvoice inv = new PurchaseInvoice();
        inv.setCompanyId(companyId);
        inv.setSupplier(supplier);
        inv.setDocNumber(numero);
        inv.setInvoiceDate(req.invoiceDate());
        inv.setDueDate(req.dueDate());
        inv.setAmount(req.amount());
        inv.setPaidAmount(BigDecimal.ZERO);
        inv.setStatus("open");
        inv.setSubtotal(detalle.subtotal());
        inv.setTaxAmount(detalle.taxTotal());
        inv.setTaxesJson(detalle.taxesJson());
        inv.setFelAuthorization(detalle.felAuthorization());
        BigDecimal porFacturar = BigDecimal.ZERO;
        BigDecimal tolerancia = PurchaseRegistrationRules.tolerance(0);
        if (req.purchaseOrderId() != null) {
            PurchaseOrder orden = orders.findByIdAndCompanyId(req.purchaseOrderId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Orden de compra " + req.purchaseOrderId() + " no encontrada"));
            if ("cancelled".equals(orden.getStatus())) {
                throw new IllegalStateException("La orden " + orden.getDocNumber() + " está cancelada: no se le puede cargar una factura.");
            }
            if (orden.getSupplier() != null && !orden.getSupplier().getId().equals(supplier.getId())) {
                throw new IllegalStateException("La orden " + orden.getDocNumber() + " es de " + orden.getSupplier().getName()
                        + ", no de " + supplier.getName() + ".");
            }
            inv.setPurchaseOrder(orden);
            tolerancia = PurchaseRegistrationRules.tolerance(orden.getItems().size());
            porFacturar = invoices.orderBalances(companyId, orden.getId()).stream()
                    .findFirst().map(OrderBalance::pending).orElse(BigDecimal.ZERO);
        }
        SupplierInvoiceRules.Split reparto = SupplierInvoiceRules.split(req.amount().subtract(detalle.recoverable()),
                porFacturar, tolerancia, Boolean.TRUE.equals(req.closesOrder()));
        inv.setMerchandiseAmount(reparto.merchandise());
        // Si no se indica proyecto, se hereda el de la orden de compra: quien
        // pidió para un proyecto no debería tener que repetirlo al facturar.
        Long projectId = req.projectId();
        if (projectId == null && inv.getPurchaseOrder() != null) {
            projectId = inv.getPurchaseOrder().getProjectId();
        }
        inv.setProjectId(projectId);
        PurchaseInvoice saved = invoices.save(inv);

        // La factura imputada se convierte en costo ejecutado del proyecto.
        Long centro = null;
        if (projectId != null) {
            Long id = projectId;
            centro = projects.findByIdAndCompanyId(projectId, companyId).orElseThrow(
                    () -> new ResourceNotFoundException("Proyecto " + id + " no encontrado")).getCostCenterId();
            ProjectCost c = new ProjectCost();
            c.setCompanyId(companyId);
            c.setProjectId(projectId);
            c.setSource("purchase");
            c.setRefId(saved.getId());
            c.setDescription(supplier.getName() + " · " + saved.getDocNumber());
            c.setAmount(req.amount());
            c.setCostDate(req.invoiceDate() != null ? req.invoiceDate() : LocalDate.now());
            projectCosts.save(c);
        }

        // Aumenta el saldo por pagar del proveedor.
        BigDecimal balance = supplier.getBalance() != null ? supplier.getBalance() : BigDecimal.ZERO;
        supplier.setBalance(balance.add(req.amount()));

        // Se le debe al proveedor: salda la mercadería recibida, separa el IVA que
        // se recupera y lo demás va al gasto. Si su mes ya se cerró, entra en el de hoy.
        posting.postCase(PostingCase.CXP_FACTURA, "purchase_invoice", saved.getId(), posting.dateFor(req.invoiceDate()),
                "Factura " + numero + " · " + supplier.getName(), numero, supplier.getName(),
                Map.of("total", req.amount(), "iva", detalle.recoverable(),
                        "mercaderia", reparto.merchandise(), "gasto", reparto.expense()),
                req.expenseAccountId(), centro);
        return toInvoice(saved);
    }

    /**
     * ¿La empresa recupera el IVA de sus compras? No, si lo deja en el costo
     * (pequeño contribuyente) o si lo quitó de los impuestos recuperables.
     */
    private boolean recuperaIva() {
        return !ajuste(PurchaseRegistrationService.KEY_COST_INCLUDES_TAX).map("true"::equalsIgnoreCase).orElse(false)
                && PurchaseRegistrationRules.recoverableCodes(
                        ajuste(PurchaseRegistrationService.KEY_RECOVERABLE_TAXES).orElse(null)).contains("IVA");
    }

    private Optional<String> ajuste(String clave) {
        return settings.findByCompanyIdAndSettingKey(tenant.getCompanyId(), clave)
                .map(CompanySetting::getSettingValue).map(String::trim).filter(v -> !v.isEmpty());
    }

    // ── Pagos a proveedor ─────────────────────────────────────────────────
    @Transactional
    public Page<PayableDtos.PaymentResponse> listPayments(Pageable pageable) {
        return paymentsRepo.findByCompanyIdOrderByPaymentDateDescAndIdDesc(tenant.getCompanyId(), pageable)
                .map(PayableService::toPayment);
    }

    @Transactional
    public PayableDtos.PaymentResponse createPayment(PayableDtos.PaymentRequest req) {
        Long companyId = tenant.getCompanyId();
        Supplier supplier = suppliers.findByIdAndCompanyId(req.supplierId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Proveedor " + req.supplierId() + " no encontrado"));
        if (req.amount().signum() <= 0) {
            throw new IllegalStateException("El monto del pago debe ser mayor que cero.");
        }
        String metodo = req.method() == null ? "" : req.method().trim().toLowerCase(Locale.ROOT);

        SupplierPayment p = new SupplierPayment();
        p.setCompanyId(companyId);
        p.setSupplier(supplier);
        p.setAmount(req.amount());
        p.setPaymentDate(req.paymentDate() != null ? req.paymentDate() : LocalDate.now());
        p.setMethod(req.method());
        p.setReference(req.reference());
        p.setNotes(req.notes());
        p.setBankAccountId(bancoDelPago(metodo, req.bankAccountId()));

        PurchaseInvoice factura = null;
        if (req.purchaseInvoiceId() != null) {
            PurchaseInvoice inv = invoices.findByIdAndCompanyId(req.purchaseInvoiceId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Factura " + req.purchaseInvoiceId() + " no encontrada"));
            BigDecimal pagado = inv.getPaidAmount() != null ? inv.getPaidAmount() : BigDecimal.ZERO;
            BigDecimal debe = inv.getAmount().subtract(pagado);
            if (req.amount().compareTo(debe) > 0) {
                throw new IllegalStateException("De la factura " + inv.getDocNumber() + " se deben Q "
                        + debe.setScale(2, RoundingMode.HALF_UP).toPlainString() + "; no se pueden pagar Q "
                        + req.amount().setScale(2, RoundingMode.HALF_UP).toPlainString() + ".");
            }
            p.setPurchaseInvoice(inv);
            BigDecimal paid = pagado.add(req.amount());
            inv.setPaidAmount(paid);
            inv.setStatus(paid.compareTo(inv.getAmount()) >= 0 ? "paid" : "partial");
            factura = inv;
        }
        SupplierPayment saved = paymentsRepo.save(p);

        // Baja el saldo por pagar del proveedor.
        BigDecimal balance = supplier.getBalance() != null ? supplier.getBalance() : BigDecimal.ZERO;
        supplier.setBalance(balance.subtract(req.amount()));

        String ref = p.getReference() != null && !p.getReference().isBlank() ? p.getReference().trim()
                : factura != null ? factura.getDocNumber() : "PAGO-" + saved.getId();
        String desc = "Pago a " + supplier.getName() + (factura == null ? "" : " · factura " + factura.getDocNumber());
        // El movimiento del banco es consecuencia del pago: sin él, la conciliación no cuadra.
        if (saved.getBankAccountId() != null) {
            var mov = banks.addMovement(saved.getBankAccountId(), new BankDtos.MovementRequest(
                    req.amount().negate(), BankMovement.RETIRO, desc, ref, saved.getPaymentDate()));
            saved.setBankMovementId(mov.id());
        }
        posting.postCase(PostingCase.CXP_PAGO, "supplier_payment", saved.getId(), saved.getPaymentDate(), desc,
                ref.length() > 60 ? ref.substring(0, 60) : ref, supplier.getName(), Map.of("monto", req.amount()),
                cuentaDelPago(saved.getBankAccountId(), metodo, req.cashAccountId()), null);
        return toPayment(saved);
    }

    /**
     * La cuenta bancaria de la que sale el dinero. Con una sola activa no hay qué
     * elegir; con varias hay que indicarla: adivinar dejaría el pago en el banco
     * equivocado. La tarjeta es la excepción, porque se liquida después.
     */
    private Long bancoDelPago(String metodo, @Nullable Long elegida) {
        boolean necesita = CON_BANCO.contains(metodo);
        if (elegida != null) return necesita || TARJETA.equals(metodo) ? elegida : null;
        if (!necesita) return null;
        List<BankDtos.AccountResponse> activas = banks.list().stream()
                .filter(b -> b.status() == null || "active".equals(b.status())).toList();
        if (activas.size() == 1) return activas.get(0).id();
        throw new IllegalStateException(activas.isEmpty()
                ? "Un pago por " + metodo + " sale de un banco y no hay cuentas bancarias activas. Registra una en Bancos y Cuentas."
                : "Un pago por " + metodo + " necesita la cuenta bancaria de la que salió el dinero.");
    }

    /** La cuenta contable de donde salió el dinero; nula para usar la de la plantilla. */
    private Long cuentaDelPago(@Nullable Long bankAccountId, String metodo, @Nullable Long cashAccountId) {
        if (bankAccountId != null) {
            Long gl = banks.get(bankAccountId).glAccountId();
            return gl != null ? gl : posting.accountIdForKey(BANCO).orElseThrow(() -> new IllegalStateException(
                    "La cuenta bancaria no tiene cuenta contable asignada. Asígnala en Bancos y Cuentas."));
        }
        if (TARJETA.equals(metodo)) return posting.accountIdForKey(BANCO).orElse(null);
        cash.require(PostingCase.CXP_PAGO, cashAccountId);
        return cashAccountId;
    }

    private static PayableDtos.InvoiceResponse toInvoice(PurchaseInvoice i) {
        return new PayableDtos.InvoiceResponse(i.getId(), i.getDocNumber(),
                i.getSupplier() != null ? i.getSupplier().getId() : null,
                i.getSupplier() != null ? i.getSupplier().getName() : null,
                i.getPurchaseOrder() != null ? i.getPurchaseOrder().getId() : null,
                i.getProjectId(),
                i.getInvoiceDate(), i.getDueDate(), i.getAmount(), i.getPaidAmount(), i.getStatus(), i.getTaxAmount());
    }

    private static PayableDtos.PaymentResponse toPayment(SupplierPayment p) {
        return new PayableDtos.PaymentResponse(p.getId(),
                p.getSupplier() != null ? p.getSupplier().getId() : null,
                p.getSupplier() != null ? p.getSupplier().getName() : null,
                p.getPurchaseInvoice() != null ? p.getPurchaseInvoice().getId() : null,
                p.getAmount(), p.getPaymentDate(), p.getMethod(), p.getReference(), p.getNotes(), p.getBankAccountId());
    }
}
