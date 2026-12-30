package com.erp_maya.pos.service;

import com.erp_maya.receivable.service.ClientAdvanceService;
import com.erp_maya.bank.service.SaleBankService;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.domain.ProductSaleUnit;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.catalog.service.ProductSaleUnits;
import com.erp_maya.catalog.service.SellStep;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.project.service.ProjectService;
import com.erp_maya.sequence.service.DocumentSequenceService;
import com.erp_maya.settings.service.TaxService;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.service.FelService;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.service.InventoryPostingService;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.invoice.service.InvoiceLooks;
import com.erp_maya.loyalty.service.SaleLoyaltyService;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.partner.service.ClientCreditPolicy;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SalePayment;
import com.erp_maya.pos.domain.SaleItem;
import com.erp_maya.pos.domain.SaleOrigin;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.marketing.domain.PromotionUsage;
import com.erp_maya.marketing.repository.PromotionUsageRepository;
import com.erp_maya.pos.repository.CashRegisterRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Ventas del POS: crea la venta con su detalle, descuenta stock y cuadra la caja. */
@Singleton
public class SaleService {

    /**
     * Catálogo de DTE de SAT que el sistema sabe emitir. La columna no lleva
     * CHECK a propósito (ver la 045): el catálogo crece y una restricción de
     * base obligaría a migrar por cada tipo. La validación vive aquí, donde
     * agregar un tipo es una línea.
     */
    private static final Set<String> DOC_TYPES = Set.of(
            "FACT", "FCAM", "FPEQ", "FESP", "NCRE", "NDEB", "NABN", "RECI");

    /** Los que modifican otro documento y por tanto exigen referencia. */
    private static final Set<String> AMENDING_TYPES = Set.of("NCRE", "NDEB", "NABN");

    /** Los que restan. Debe coincidir con el CASE de signed_total en la 045. */
    private static final Set<String> NEGATIVE_TYPES = Set.of("NCRE", "NABN");

    // IVA Guatemala 12% incluido en el precio.

    private final SaleRepository sales;
    private final ProductRepository products;
    private final BranchRepository branches;
    private final ClientRepository clients;
    private final UserRepository users;
    private final CashRegisterRepository registers;
    private final PromotionUsageRepository promotionUsage;
    private final StockService stockService;
    private final InventoryPostingService accounting;
    private final FelService fel;
    private final TaxService taxService;
    private final ProjectRepositories.Projects projects;
    private final DocumentSequenceService sequences;
    private final PostingService posting;
    private final ProjectService projectService;
    private final SaleDiscountPolicy discountPolicy;
    private final ClientCreditPolicy creditPolicy;
    private final PosCreditService posCredit;
    private final SaleStockPolicy stockPolicy;
    private final SaleLoyaltyService loyalty;
    private final SaleBankService banks;
    private final ClientAdvanceService advances;
    private final ProductSaleUnits saleUnits;
    private final InvoiceLooks looks;
    private final TenantContext tenant;

    public SaleService(SaleRepository sales, ProductRepository products, BranchRepository branches,
                       ClientRepository clients, UserRepository users, CashRegisterRepository registers,
                       PromotionUsageRepository promotionUsage,
                       StockService stockService, InventoryPostingService accounting, FelService fel, TenantContext tenant,
                       TaxService taxService, ProjectRepositories.Projects projects,
                       ProjectService projectService, SaleDiscountPolicy discountPolicy, DocumentSequenceService sequences,
                       PostingService posting, ClientCreditPolicy creditPolicy, SaleLoyaltyService loyalty,
                       SaleBankService banks, ClientAdvanceService advances, ProductSaleUnits saleUnits,
                       PosCreditService posCredit, SaleStockPolicy stockPolicy, InvoiceLooks looks) {
        this.looks = looks;
        this.posCredit = posCredit;
        this.stockPolicy = stockPolicy;
        this.saleUnits = saleUnits;
        this.banks = banks;
        this.advances = advances;
        this.creditPolicy = creditPolicy;
        this.loyalty = loyalty;
        this.posting = posting;
        this.projects = projects;
        this.sequences = sequences;
        this.projectService = projectService;
        this.discountPolicy = discountPolicy;
        this.sales = sales;
        this.products = products;
        this.branches = branches;
        this.clients = clients;
        this.users = users;
        this.registers = registers;
        this.promotionUsage = promotionUsage;
        this.stockService = stockService;
        this.accounting = accounting;
        this.fel = fel;
        this.taxService = taxService;
        this.tenant = tenant;
    }

    @Transactional
    public Page<SaleDtos.Response> list(Pageable pageable) {
        return sales.findByCompanyIdOrderBySaleDateDescAndIdDesc(tenant.getCompanyId(), pageable)
                .map(SaleService::toResponse);
    }

    @Transactional
    public SaleDtos.Response get(Long id) {
        return toResponse(sales.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Venta " + id + " no encontrada")));
    }

    /**
     * Venta del POS o factura de un proyecto. Su descuento libre pasa por
     * Autorizaciones: quien llama no puede decir que ya está revisado.
     *
     * @param cajeroId quien tiene la sesión abierta: es quien cobra, diga lo que diga la petición
     */
    @Transactional
    public SaleDtos.Response create(SaleDtos.Request req, @Nullable Long cajeroId) {
        return registrar(req, cajeroId != null ? cajeroId : req.userId(), true,
                req.projectId() != null ? SaleOrigin.PROYECTOS : SaleOrigin.POS);
    }

    /**
     * Factura que arma otro módulo del ERP, que ya revisó su descuento con sus
     * propios permisos (Caja clínica). No se expone en la API.
     *
     * @param origen qué módulo la emite ({@link SaleOrigin})
     */
    @Transactional
    public SaleDtos.Response createInterna(SaleDtos.Request req, String origen) {
        return registrar(req, req.userId(), false, origen);
    }

    private SaleDtos.Response registrar(SaleDtos.Request req, @Nullable Long cajeroId, boolean delMostrador, String origen) {
        Long companyId = tenant.getCompanyId();
        User user = cajeroId == null ? null : users.findByIdAndCompanyId(cajeroId, companyId).orElse(null);
        // La sucursal es obligatoria en la base, pero quien factura un avance de
        // proyecto desde la oficina no tiene por qué elegirla: se toma la del
        // usuario y, si no tiene, la de la empresa. El POS la sigue mandando.
        Branch branch = resolveBranch(req.branchId(), user, companyId);

        Sale sale = new Sale();
        sale.setCompanyId(companyId);
        sale.setOrigin(origen);
        sale.setBranch(branch);
        sale.setUser(user);
        sale.setSaleDate(Instant.now());
        sale.setPaymentMethod(req.paymentMethod());
        sale.setStatus(req.status() != null ? req.status() : "paid");
        // Tipo de documento. Sin `docType` es factura, que es lo que el POS
        // emitía implícitamente antes de la 045: nada de lo existente cambia.
        String docType = req.docType() == null || req.docType().isBlank()
                ? "FACT" : req.docType().toUpperCase();
        if (!DOC_TYPES.contains(docType)) {
            throw new IllegalArgumentException("Tipo de documento no reconocido: " + docType);
        }
        // Una nota de crédito hace lo contrario de una venta: por este camino
        // sacaba otra vez la existencia y subía la caja. Se emite en un solo
        // lugar, que toma cliente, precios e IVA de la factura.
        if (NEGATIVE_TYPES.contains(docType)) {
            throw new IllegalStateException("Las notas de crédito se emiten en Devoluciones (POST /api/credit-notes), "
                    + "a partir de la factura que devuelven.");
        }
        // Una ND que no dice a qué documento modifica es inservible: SAT la
        // rechaza y sin la referencia tampoco se puede cuadrar contra el original.
        if (AMENDING_TYPES.contains(docType) && req.relatedSaleId() == null) {
            throw new IllegalStateException(
                    "Una " + docType + " debe referenciar el documento que modifica");
        }
        if (req.relatedSaleId() != null) {
            Sale original = sales.findByIdAndCompanyId(req.relatedSaleId(), companyId).orElseThrow(
                    () -> new ResourceNotFoundException(
                            "Documento " + req.relatedSaleId() + " no encontrado"));
            sale.setRelatedSaleId(req.relatedSaleId());
            sale.setOrigin(original.getOrigin());
        }
        sale.setDocType(docType);
        String series = req.series() != null && !req.series().isBlank() ? req.series() : "A";
        sale.setSeries(series);
        sale.setReason(req.reason());
        // Correlativo por tipo y serie. Antes esto era "T-" + epochMillis: ni
        // correlativo, ni legible, ni buscable. Se respeta el número que venga
        // en la petición por si se está migrando historia de otro sistema.
        sale.setDocNumber(req.docNumber() != null && !req.docNumber().isBlank()
                ? req.docNumber() : sequences.next(docType, series));
        if (req.clientId() != null) {
            clients.findByIdAndCompanyId(req.clientId(), companyId).ifPresent(sale::setClient);
        }
        boolean credit = Boolean.TRUE.equals(req.credit());
        sale.setCredit(credit);
        // Una nota puede corregir una venta vieja al crédito que quedó sin cliente.
        if (credit && !AMENDING_TYPES.contains(docType)) {
            if (sale.getClient() == null) {
                throw new IllegalStateException("Una venta al crédito necesita un cliente: sin él no hay a quién cobrarle.");
            }
            // La factura de un proyecto también puede ir al crédito, pero esa no la decide la caja.
            if (delMostrador && req.projectId() == null) posCredit.revisar(sale.getClient());
        }

        // Una venta al fiado no mueve dinero, así que no pertenece a ningún
        // arqueo: facturar un avance de proyecto a crédito es trabajo de
        // oficina y no debería exigir que haya una caja abierta.
        //
        // Lo que NO se permite es una venta de CONTADO sin turno: sería la
        // puerta de atrás al control de cajas que valida justo aquí abajo.
        CashRegister register = null;
        if (req.cashRegisterId() != null) {
            register = registers.findByIdAndCompanyId(req.cashRegisterId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException(
                            "Turno de caja " + req.cashRegisterId() + " no encontrado"));
            if (!"open".equals(register.getStatus())) {
                throw new IllegalStateException("El turno de caja está " + register.getStatus()
                        + "; abre una caja antes de cobrar.");
            }
            if (register.getBusinessDate() != null && !LocalDate.now().equals(register.getBusinessDate())) {
                throw new IllegalStateException("El turno abierto es del " + register.getBusinessDate()
                        + ". Ciérralo con el arqueo de ese día antes de cobrar hoy.");
            }
            sale.setCashRegister(register);
        } else if (!credit) {
            throw new IllegalStateException(
                    "Una venta de contado necesita un turno de caja abierto.");
        }

        // Antes de leer los productos: la existencia y el costo que se lean ya no cambian.
        stockService.lock(req.items().stream().map(SaleDtos.ItemRequest::productId).toList());
        BigDecimal total = BigDecimal.ZERO;
        for (SaleDtos.ItemRequest ir : req.items()) {
            // Sin producto es un renglón de servicio: no existe en catálogo, no
            // toca bodega y su nombre es el concepto que venga en la petición.
            if (ir.productId() == null && (ir.concept() == null || ir.concept().isBlank())) {
                throw new IllegalStateException(
                        "Un renglón sin producto necesita un concepto que describa lo que se cobra");
            }
            Product product = ir.productId() == null ? null
                    : products.findByIdAndCompanyId(ir.productId(), companyId)
                        .orElseThrow(() -> new ResourceNotFoundException(
                                "Producto " + ir.productId() + " no encontrado"));
            // Sin unidad se vende en la del producto, como siempre lo mandó la caja.
            ProductSaleUnit unidad = product == null || ir.saleUnitId() == null ? null : saleUnits.forSale(product, ir.saleUnitId());
            String nombre = product == null ? ir.concept()
                    : unidad == null ? product.getName() : product.getName() + " (" + unidad.getName() + ")";
            // De cuánto en cuánto se vende es para el mostrador; Caja clínica cobra lo que
            // se usó en la cita, que puede ser media ampolla.
            if (product != null && delMostrador) {
                SellStep.revisar(nombre, ir.quantity(), unidad == null ? product.getSellStep() : unidad.getSellStep());
            } else SellStep.revisarCantidad(nombre, ir.quantity());
            BigDecimal discount = ir.discount() != null ? ir.discount().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
            // Cada renglón al centavo, como lo suma la caja: si no, con 12.375 metros el
            // total de aquí y el de la pantalla pueden diferir.
            BigDecimal lineTotal = ir.unitPrice().multiply(ir.quantity()).setScale(2, RoundingMode.HALF_UP).subtract(discount);

            SaleItem item = new SaleItem();
            item.setProduct(product);
            item.setConcept(ir.concept());
            item.setQuantity(ir.quantity());
            if (product != null) {
                BigDecimal factor = unidad == null ? BigDecimal.ONE : unidad.getFactor();
                item.setSaleUnitId(unidad == null ? null : unidad.getId());
                item.setUnitName(unidad == null ? product.getUnit() : unidad.getName());
                item.setUnitFactor(factor);
                item.nameAs(product.getName(), product.getSku());
                item.setStockQuantity(ProductSaleUnits.inStock(ir.quantity(), factor));
            }
            item.setUnitPrice(ir.unitPrice());
            item.setDiscount(discount);
            // El origen decide si el descuento necesitó autorización y alimenta
            // las estadísticas de promociones.
            item.setDiscountSource(discount.signum() == 0 ? "none"
                    : (ir.promotionId() != null ? "promo"
                       : (!delMostrador && ir.discountSource() != null ? ir.discountSource() : "manual")));
            item.setPromotionId(ir.promotionId());
            item.setLineTotal(lineTotal);
            sale.addItem(item);
            total = total.add(lineTotal);
        }

        // Descuento manual sobre el total, aparte de los de línea.
        BigDecimal headerDiscount = req.discountTotal() != null
                ? req.discountTotal().setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        sale.setProjectId(req.projectId());
        if (headerDiscount.signum() > 0) {
            if (headerDiscount.compareTo(total) > 0) {
                throw new IllegalStateException("El descuento no puede superar el total de la venta");
            }
            BigDecimal base = total;
            total = total.subtract(headerDiscount);
            sale.setDiscountTotal(headerDiscount);
            // El % efectivo es lo que evalúa la regla de autorización: Q500 sobre
            // una compra de Q600 es 83%, aunque el monto parezca pequeño.
            sale.setDiscountPercent(base.signum() == 0 ? BigDecimal.ZERO
                    : headerDiscount.multiply(BigDecimal.valueOf(100))
                        .divide(base, 3, RoundingMode.HALF_UP));
        }

        if (delMostrador && !AMENDING_TYPES.contains(docType)) stockPolicy.revisar(sale, req.stockAuthorizationId());
        Long autorizacion = delMostrador ? discountPolicy.revisar(sale, headerDiscount, req.authorizationId()) : null;

        // Puntos canjeados: rebajan lo que queda después del descuento, y van
        // aparte de él porque no los autoriza nadie, son del cliente.
        BigDecimal porPuntos = loyalty.canjear(sale, req.loyaltyPoints(), total);
        total = total.subtract(porPuntos);
        sale.setDiscountTotal(sale.getDiscountTotal().add(porPuntos));

        BigDecimal rate = taxService.rate();
        BigDecimal tax = total.multiply(TaxService.factorOverGross(rate)).setScale(2, RoundingMode.HALF_UP);
        sale.setTaxRate(rate);
        sale.setTotal(total);
        // Después de calcular el total y antes de guardar: el umbral se mide
        // sobre el monto del documento, que hasta esta línea no existía.
        Long paraElProyecto = projectService.autorizarFactura(req.projectId(), total, req.authorizationId(), sale.getDocNumber());
        // En la venta queda la que de verdad usó, no la que venga en la petición.
        sale.setAuthorizationId(autorizacion != null ? autorizacion : paraElProyecto);
        // Una nota de débito corrige algo ya vendido: el bloqueo no la frena.
        if (!AMENDING_TYPES.contains(docType)) {
            creditPolicy.revisar(sale.getClient(), credit, total, req.creditAuthorizationId(), sale.getDocNumber());
        }
        // El plazo que tiene hoy: cambiarlo después no mueve las ya emitidas.
        if (credit && sale.getClient() != null) sale.setDueDate(ClientCreditPolicy.vencimiento(sale.getClient()));
        sale.setTax(tax);
        sale.setSubtotal(total.subtract(tax));

        // Pago dividido (103): las formas de pago suman el total; con varias,
        // la venta dice «mixto». Sin ellas, todo se pagó con paymentMethod.
        List<SalePaymentRules.Pago> pagos = null;
        if (req.payments() != null && !req.payments().isEmpty()) {
            if (credit) throw new IllegalStateException("Una venta al crédito no lleva formas de pago.");
            pagos = SalePaymentRules.validar(req.payments(), total);
            sale.setPaymentMethod(SalePaymentRules.resumen(pagos));
            for (SalePaymentRules.Pago p : pagos) {
                SalePayment sp = new SalePayment();
                sp.setMethod(p.method());
                sp.setAmount(p.amount());
                sp.setReference(p.reference());
                sale.addPayment(sp);
            }
        }
        sale.setInvoiceLookId(looks.paraEmitir(sale));
        Sale saved = sales.save(sale);

        // Uso de promociones: hasta ahora esta tabla no se alimentaba de ventas
        // reales, así que los "usos" y "ahorro" del módulo salían de datos mock.
        for (SaleItem item : saved.getItems()) {
            if (item.getPromotionId() == null || item.getDiscount().signum() == 0) continue;
            PromotionUsage use = new PromotionUsage();
            use.setCompanyId(companyId);
            use.setPromotionId(item.getPromotionId());
            use.setSaleId(saved.getId());
            use.setAmountSaved(item.getDiscount());
            use.setReference(saved.getDocNumber());
            promotionUsage.save(use);
        }

        // Kardex + descuento de existencias por cada renglón.
        List<StockMovement> salidas = new ArrayList<>();
        for (SaleItem item : saved.getItems()) {
            if (item.getProduct() == null) continue;   // renglón de servicio
            salidas.addAll(stockService.move(item.getProduct(), branch, user, "sale",
                    item.getStockQuantity().negate(), "sale", saved.getDocNumber(), null));
        }

        // Cuadre de caja. El crédito queda fuera: al cerrar el turno se cuenta
        // el dinero que hay en la gaveta, y de una venta al fiado no entró
        // ninguno. Cuando se cobre, será un abono con su propio recibo.
        if (register != null && !credit) {
            register.setSalesTotal(register.getSalesTotal().add(total));
            // Cada pago a su medio: el efectivo es lo que se arquea en la gaveta.
            Map<String, BigDecimal> medios = pagos != null ? SalePaymentRules.porMedio(pagos)
                    : SalePaymentRules.porMedio(req.paymentMethod(), total);
            register.setSalesCash(register.getSalesCash().add(medios.get(SalePaymentRules.EFECTIVO)));
            register.setSalesCard(register.getSalesCard().add(medios.get(SalePaymentRules.TARJETA)));
            registers.update(register);
        } else if (register != null) {
            // Un dato aparte en el corte: ni al total ni al efectivo esperado.
            register.setSalesCredit(register.getSalesCredit().add(total));
            registers.update(register);
        }

        contabilizar(saved);
        // La tarjeta y la transferencia, al banco que las recibe; al crédito, lo que el
        // cliente ya había adelantado baja lo que debe de esta factura.
        if (!saved.isCredit()) banks.registrar(saved, medios(saved, saved.getTotal()));
        advances.aplicar(saved);
        // Lo que costó lo vendido, aparte: su propia partida y su propia plantilla.
        accounting.costOfSale(InventoryPostingService.SALE, saved.getId(), "Costo de la venta " + saved.getDocNumber(),
                saved.getDocNumber(), saved.getClient() != null ? saved.getClient().getName() : null, salidas,
                costCenterOf(saved.getProjectId()));
        loyalty.registrar(saved);

        // DTE de la venta. En Guatemala toda venta pagada emite factura, así que nace con ella
        // en la misma transacción; al certificador se envía después de confirmarla (FelJobs).
        if ("paid".equalsIgnoreCase(saved.getStatus())) {
            fel.certify(new FelDtos.CertifyRequest(
                    saved.getId(), saved.getDocType(), saved.getSeries()));
        }

        return toResponse(saved);
    }

    /**
     * Registra la entrega del impreso original al cliente.
     *
     * No valida que esté saldada a propósito: retener la factura hasta el pago
     * final es una costumbre, no una regla, y hay motivos legítimos para
     * entregarla antes. Lo que importa es que quede constancia de cuándo salió.
     */
    @Transactional
    public SaleDtos.Response deliver(Long id, SaleDtos.DeliverRequest req) {
        Sale s = sales.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Documento " + id + " no encontrado"));
        if (s.getDeliveredAt() == null) {
            s.setDeliveredAt(Instant.now());
            s.setDeliveredTo(req != null && req.deliveredTo() != null && !req.deliveredTo().isBlank()
                    ? req.deliveredTo().trim() : null);
            sales.update(s);
        }
        return toResponse(s);
    }

    /**
     * Lleva la venta al libro mayor con la plantilla asociada a su caso de uso.
     * La plantilla por defecto (DefaultPostingTemplates) es:
     *
     *   Contado    Caja      débito total
     *   Crédito    Clientes  débito total
     *              Ingresos            crédito base
     *              IVA débito          crédito impuesto
     *
     * El IVA en Guatemala va incluido en el precio, así que el ingreso es el
     * total MENOS el impuesto — no el total. Registrar el total como ingreso
     * inflaría las ventas en un 12% y pagaría ISR de más.
     *
     * Las notas de crédito no pasan por aquí: ver CreditNoteService.
     */
    private void contabilizar(Sale sale) {
        BigDecimal total = sale.getTotal();
        if (total == null || total.signum() == 0) return;

        BigDecimal tax = sale.getTax() != null ? sale.getTax() : BigDecimal.ZERO;
        BigDecimal base = total.subtract(tax);

        // Al fiado el cargo es una cuenta por cobrar; de contado, dinero que
        // entró a la caja: son dos casos de uso, cada uno con su plantilla.
        Long cc = costCenterOf(sale.getProjectId());
        String ref = sale.getDocNumber();
        String desc = "Venta " + ref;

        // Qué cuentas se mueven lo decide la plantilla asociada al caso de uso
        // (Contabilidad → Partidas automáticas); aquí solo se entregan los montos.
        PostingCase caso = sale.isCredit() ? PostingCase.POS_VENTA_CREDITO : PostingCase.POS_VENTA_CONTADO;
        Map<String, BigDecimal> montos = new java.util.HashMap<>(Map.of("total", total, "base", base, "iva", tax));
        // De contado, también el monto por medio de pago (103): la plantilla
        // puede mandar la tarjeta o la transferencia a su banco.
        if (!sale.isCredit()) montos.putAll(medios(sale, total));
        posting.postCase(caso, "sale", sale.getId(), LocalDate.now(), desc, ref, null, montos, null, cc);
    }

    /**
     * El monto de la venta por medio de pago: de sus formas de pago si se
     * dividió, o todo al medio de la venta. Con el signo de `total` (una NCRE
     * lo trae negativo).
     */
    static Map<String, BigDecimal> medios(Sale sale, BigDecimal total) {
        if (sale.getPayments() == null || sale.getPayments().isEmpty()) {
            return SalePaymentRules.porMedio(sale.getPaymentMethod(), total);
        }
        Map<String, BigDecimal> m = SalePaymentRules.porMedio(sale.getPayments().stream()
                .map(p -> new SalePaymentRules.Pago(p.getMethod(), p.getAmount(), p.getReference())).toList());
        if (total.signum() < 0) m.replaceAll((k, v) -> v.negate());
        return m;
    }

    /** El centro de costo del proyecto, para que los reportes filtren por él. */
    private Long costCenterOf(Long projectId) {
        if (projectId == null) return null;
        return projects.findById(projectId).map(Project::getCostCenterId).orElse(null);
    }

    private Branch resolveBranch(Long branchId, User user, Long companyId) {
        if (branchId != null) {
            return branches.findByIdAndCompanyId(branchId, companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Sucursal " + branchId + " no encontrada"));
        }
        if (user != null && user.getBranch() != null) return user.getBranch();
        return branches.findByCompanyId(companyId).stream().findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "La empresa no tiene ninguna sucursal configurada"));
    }

    /**
     * El signo para la respuesta. La columna generada es la fuente de verdad y
     * la que suman todas las agregaciones; pero recién insertada la entidad
     * todavía no la trae de vuelta, y devolver null en el POST sería un bache
     * para el consumidor. Mismo criterio que la 045, aplicado en memoria.
     */
    static BigDecimal signedOf(Sale s) {
        if (s.getSignedTotal() != null) return s.getSignedTotal();
        BigDecimal t = s.getTotal() != null ? s.getTotal() : BigDecimal.ZERO;
        return NEGATIVE_TYPES.contains(s.getDocType()) ? t.negate() : t;
    }

    /** ¿El documento resta de lo vendido? (notas de crédito y de abono) */
    static boolean resta(Sale s) {
        return resta(s.getDocType());
    }

    public static boolean resta(@Nullable String docType) {
        return docType != null && NEGATIVE_TYPES.contains(docType.toUpperCase(Locale.ROOT));
    }

    /** Paquete y no privado: SaleVoidService devuelve la venta anulada con la misma forma. */
    static SaleDtos.Response toResponse(Sale s) {
        var items = s.getItems().stream().map(i -> new SaleDtos.ItemResponse(
                i.getId(), i.getProduct() != null ? i.getProduct().getId() : null,
                i.description(),
                i.getQuantity(), i.getUnitPrice(), i.getDiscount(), i.getLineTotal(),
                i.getSaleUnitId(), i.unitLabel(), i.getUnitFactor())).toList();
        return new SaleDtos.Response(s.getId(), s.getDocNumber(), s.getDocType(), s.getSeries(),
                s.getRelatedSaleId(), s.getReason(),
                s.getClient() != null ? s.getClient().getId() : null,
                s.getClient() != null ? s.getClient().getName() : null,
                s.getBranch() != null ? s.getBranch().getId() : null,
                s.getBranch() != null ? s.getBranch().getName() : null,
                s.getUser() != null ? s.getUser().getId() : null,
                s.getCashRegister() != null ? s.getCashRegister().getId() : null,
                s.getSaleDate(), s.getPaymentMethod(), s.getSubtotal(), s.getTax(), s.getTaxRate(), s.getTotal(), signedOf(s), s.isCredit(), s.getProjectId(),
                s.getDeliveredAt(), s.getDeliveredTo(),
                s.getStatus(), items, s.getVoidedAt(), s.getVoidReason(),
                s.getPayments() == null ? List.of() : s.getPayments().stream()
                        .map(p -> new SaleDtos.PaymentResponse(p.getMethod(), p.getAmount(), p.getReference())).toList(),
                s.getDueDate(), s.getLoyaltyPointsEarned(), s.getLoyaltyPointsRedeemed(), s.getFiscalNumber());
    }
}
