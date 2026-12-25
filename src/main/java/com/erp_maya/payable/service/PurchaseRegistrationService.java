package com.erp_maya.payable.service;

import com.erp_maya.agent.attachment.AgentAttachmentService;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.catalog.service.ProductService;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.partner.domain.Supplier;
import com.erp_maya.partner.repository.SupplierRepository;
import com.erp_maya.payable.domain.PurchaseInvoice;
import com.erp_maya.payable.dto.PayableDtos;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos.BranchView;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos.Line;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos.LineView;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos.Preview;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos.SupplierView;
import com.erp_maya.payable.dto.PurchaseRegistrationDtos.TaxView;
import com.erp_maya.payable.repository.PurchaseInvoiceRepository;
import com.erp_maya.purchasing.dto.PurchaseOrderDtos;
import com.erp_maya.purchasing.service.PurchaseOrderService;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import com.erp_maya.settings.service.TaxService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.ObjectMapper;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import static com.erp_maya.payable.service.PurchaseRegistrationRules.money;
import static com.erp_maya.payable.service.PurchaseRegistrationRules.nz;

/**
 * Registra una compra a partir de una factura de proveedor, en una sola
 * transacción: el proveedor (si es nuevo), los productos nuevos, la orden de
 * compra recibida en bodega (existencias y costo promedio, con sus lotes) y
 * la factura por pagar con su desglose de impuestos y su imagen de respaldo.
 *
 * Reusa los mismos servicios que la captura manual (órdenes de compra,
 * recepción y CxP): una compra registrada por el asistente queda igual que
 * una capturada a mano.
 *
 * La vista previa y el registro corren las mismas cuentas sobre el mismo
 * cuerpo. Si la vista previa tiene errores, el registro se niega con ellos.
 */
@Singleton
public class PurchaseRegistrationService {

    /** El IVA se queda en el costo del inventario (la empresa no lo recupera). */
    public static final String KEY_COST_INCLUDES_TAX = "purchasing.cost_includes_tax";
    /** Impuestos que se recuperan como crédito fiscal, separados por coma. */
    public static final String KEY_RECOVERABLE_TAXES = "purchasing.recoverable_taxes";
    /** Tipo de los productos que se crean desde una factura (sellable, raw_material…). */
    public static final String KEY_NEW_PRODUCT_TYPE = "purchasing.new_product_item_type";

    private static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");

    private final SupplierRepository suppliers;
    private final ProductRepository products;
    private final ProductService productService;
    private final BranchRepository branches;
    private final UserRepository users;
    private final CompanySettingRepository settings;
    private final TaxService taxes;
    private final PurchaseOrderService orders;
    private final PayableService payables;
    private final PurchaseInvoiceRepository invoices;
    private final AgentAttachmentService attachments;
    private final ObjectMapper json;
    private final TenantContext tenant;

    public PurchaseRegistrationService(SupplierRepository suppliers, ProductRepository products,
                                       ProductService productService, BranchRepository branches,
                                       UserRepository users, CompanySettingRepository settings, TaxService taxes,
                                       PurchaseOrderService orders, PayableService payables,
                                       PurchaseInvoiceRepository invoices, AgentAttachmentService attachments,
                                       ObjectMapper json, TenantContext tenant) {
        this.suppliers = suppliers;
        this.products = products;
        this.productService = productService;
        this.branches = branches;
        this.users = users;
        this.settings = settings;
        this.taxes = taxes;
        this.orders = orders;
        this.payables = payables;
        this.invoices = invoices;
        this.attachments = attachments;
        this.json = json;
        this.tenant = tenant;
    }

    @Transactional
    public Preview preview(PurchaseRegistrationDtos.Request req, @Nullable Long userId) {
        return calcular(req, userId).vista();
    }

    @Transactional
    public PurchaseRegistrationDtos.Registered register(PurchaseRegistrationDtos.Request req, @Nullable Long userId) {
        Calculo c = calcular(req, userId);
        Preview v = c.vista();
        if (!v.ready()) {
            throw new IllegalStateException(String.join(" ", v.errors()));
        }
        Long companyId = tenant.getCompanyId();

        // 1. Proveedor: el que se eligió, el del NIT o uno nuevo.
        Supplier proveedor = c.proveedor();
        boolean proveedorNuevo = proveedor == null;
        if (proveedorNuevo) {
            proveedor = new Supplier();
            proveedor.setCompanyId(companyId);
            proveedor.setName(v.supplier().name());
            proveedor.setNit(limpio(req.supplier().nit()));
            proveedor.setBalance(BigDecimal.ZERO);
            proveedor.setStatus("active");
            proveedor = suppliers.save(proveedor);
        }

        // 2. Productos nuevos y renglones que entran a bodega.
        String tipoNuevo = ajuste(KEY_NEW_PRODUCT_TYPE).orElse("sellable");
        List<Long> creados = new ArrayList<>();
        List<PurchaseOrderDtos.ItemRequest> items = new ArrayList<>();
        List<LineView> aBodega = new ArrayList<>();
        for (LineView l : v.lines()) {
            if ("skip".equals(l.action())) continue;
            Long productId = l.productId();
            if ("new".equals(l.action())) {
                Line pedida = req.lines().get(l.index());
                Product p = productService.createFromPurchase(
                        pedida.newProduct().name(), pedida.newProduct().unit(), pedida.newProduct().categoryId(),
                        tipoNuevo, l.unitCost(), l.lotControl(),
                        "Creado al registrar la factura " + v.docNumber() + " de " + proveedor.getName()
                                + (l.description() != null ? " («" + l.description() + "»)" : "") + ".");
                productId = p.getId();
                creados.add(productId);
            }
            items.add(new PurchaseOrderDtos.ItemRequest(productId, l.quantity(), l.unitCost()));
            aBodega.add(l);
        }

        // 3. Orden de compra recibida completa: existencias, costo promedio y lotes.
        PurchaseOrderDtos.Response oc = null;
        if (!items.isEmpty()) {
            oc = orders.create(new PurchaseOrderDtos.Request(null, proveedor.getId(),
                    v.branch() != null ? v.branch().id() : null, null, v.invoiceDate(),
                    "Factura " + v.docNumber() + (req.notes() != null && !req.notes().isBlank() ? " · " + req.notes().trim() : ""),
                    items));
            List<PurchaseOrderDtos.ReceiptItem> recibir = new ArrayList<>();
            for (int i = 0; i < oc.items().size(); i++) {
                PurchaseOrderDtos.ItemResponse it = oc.items().get(i);
                LineView l = aBodega.get(i);
                List<PurchaseOrderDtos.ReceiptLot> lotes = "none".equals(it.lotControl()) ? null
                        : List.of(new PurchaseOrderDtos.ReceiptLot(l.lot(), l.expiry(), it.qtyOrdered()));
                recibir.add(new PurchaseOrderDtos.ReceiptItem(it.id(), it.qtyOrdered(), lotes));
            }
            oc = orders.receive(oc.id(), new PurchaseOrderDtos.ReceiveRequest(recibir), userId);
        }

        // 4. La factura por pagar, con su desglose. Es la única de su orden: si el
        // costo de los renglones y la base difieren, la diferencia se salda.
        PayableDtos.InvoiceResponse factura = payables.createInvoice(
                new PayableDtos.InvoiceRequest(v.docNumber(), proveedor.getId(), oc != null ? oc.id() : null, null,
                        v.invoiceDate(), v.dueDate(), v.total(), v.taxTotal(), null, true),
                new PayableService.Breakdown(v.subtotal(), v.taxTotal(), recuperable(v),
                        v.taxes().isEmpty() ? null : aJson(v.taxes()), limpio(v.felAuthorization())));

        // 5. El costo de cada producto con este proveedor (para reconocerlo la próxima vez).
        for (int i = 0; i < aBodega.size(); i++) {
            Long productId = items.get(i).productId();
            productService.rememberSupplierCost(productId, proveedor.getId(), aBodega.get(i).unitCost());
        }

        // 6. La imagen de la factura queda como su respaldo.
        if (req.attachmentId() != null) {
            attachments.linkToPurchaseInvoice(req.attachmentId(), factura.id());
        }

        return new PurchaseRegistrationDtos.Registered(factura.id(), factura.docNumber(), proveedor.getId(),
                proveedor.getName(), proveedorNuevo, oc != null ? oc.id() : null, oc != null ? oc.docNumber() : null,
                creados, aBodega.size(), v.subtotal(), v.taxTotal(), v.total());
    }

    /** El impuesto que va a crédito fiscal: ninguno, si la empresa lo deja en el costo. */
    private static BigDecimal recuperable(Preview v) {
        if (v.costIncludesTax()) return BigDecimal.ZERO;
        return v.taxes().stream().filter(TaxView::recoverable).map(TaxView::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // ── Cálculo común ─────────────────────────────────────────────────────

    private record Calculo(Preview vista, @Nullable Supplier proveedor) {
    }

    private Calculo calcular(PurchaseRegistrationDtos.Request req, @Nullable Long userId) {
        Long companyId = tenant.getCompanyId();
        List<String> errores = new ArrayList<>();
        List<String> avisos = new ArrayList<>();

        // Proveedor
        Supplier proveedor = null;
        PurchaseRegistrationDtos.SupplierRef ref = req.supplier();
        String nit = PurchaseRegistrationRules.nit(ref.nit());
        if (ref.id() != null) {
            proveedor = suppliers.findByIdAndCompanyId(ref.id(), companyId).orElse(null);
            if (proveedor == null) errores.add("El proveedor elegido ya no existe; elija otro.");
        } else if (nit != null) {
            proveedor = suppliers.findByCompanyId(companyId).stream()
                    .filter(s -> nit.equals(PurchaseRegistrationRules.nit(s.getNit())))
                    .min(Comparator.comparing(Supplier::getId))
                    .orElse(null);
        }
        String nombreNuevo = limpio(ref.name());
        SupplierView vistaProveedor;
        if (proveedor != null) {
            vistaProveedor = new SupplierView(proveedor.getId(), proveedor.getName(), proveedor.getNit(), "existing",
                    proveedor.getPaymentTerms());
        } else if (ref.id() == null && nombreNuevo != null) {
            vistaProveedor = new SupplierView(null, nombreNuevo, limpio(ref.nit()), "new", null);
            if (nit == null) avisos.add("El proveedor nuevo no trae NIT: revíselo en la factura.");
        } else {
            vistaProveedor = new SupplierView(null, nombreNuevo, limpio(ref.nit()), "missing", null);
            if (ref.id() == null) errores.add("Falta el proveedor: elija uno o indique su nombre.");
        }

        // Documento y fechas
        String documento = limpio(req.docNumber());
        if (documento == null) errores.add("Falta el número de la factura.");
        LocalDate hoy = LocalDate.now(GUATEMALA);
        LocalDate fecha = req.invoiceDate() != null ? req.invoiceDate() : hoy;
        if (fecha.isAfter(hoy.plusDays(1))) errores.add("La fecha de la factura (" + fecha + ") es futura.");
        LocalDate vence = PurchaseRegistrationRules.dueDate(req.dueDate(), fecha,
                proveedor != null ? proveedor.getPaymentTerms() : null);
        if (vence.isBefore(fecha)) errores.add("El vencimiento no puede ser antes de la fecha de la factura.");

        Long duplicada = null;
        if (proveedor != null && documento != null) {
            duplicada = invoices.findByCompanyIdAndSupplierIdAndDocNumber(companyId, proveedor.getId(), documento)
                    .map(PurchaseInvoice::getId).orElse(null);
            if (duplicada != null) {
                errores.add("La factura " + documento + " de " + proveedor.getName() + " ya está registrada.");
            }
        }

        // Sucursal donde entra la mercadería
        List<Branch> sucursales = branches.findByCompanyId(companyId).stream()
                .filter(b -> b.getStatus() == null || !"inactive".equalsIgnoreCase(b.getStatus()))
                .sorted(Comparator.comparing(Branch::getId)).toList();
        Branch sucursal = null;
        if (req.branchId() != null) {
            sucursal = sucursales.stream().filter(b -> b.getId().equals(req.branchId())).findFirst().orElse(null);
            if (sucursal == null) errores.add("La sucursal elegida no existe.");
        } else {
            Branch delUsuario = userId == null ? null
                    : users.findByIdAndCompanyId(userId, companyId).map(User::getBranch).orElse(null);
            sucursal = delUsuario != null ? delUsuario : sucursales.stream().findFirst().orElse(null);
        }

        // Impuestos
        Set<String> recuperables = PurchaseRegistrationRules.recoverableCodes(ajuste(KEY_RECOVERABLE_TAXES).orElse(null));
        List<TaxView> vistaImpuestos = new ArrayList<>();
        BigDecimal impuestos = BigDecimal.ZERO;
        BigDecimal recuperable = BigDecimal.ZERO;
        BigDecimal iva = null;
        for (PurchaseRegistrationDtos.Tax t : req.taxes() == null ? List.<PurchaseRegistrationDtos.Tax>of() : req.taxes()) {
            String codigo = t.code().trim().toUpperCase(Locale.ROOT);
            BigDecimal monto = money(t.amount());
            if (monto.signum() < 0) errores.add("El impuesto " + codigo + " no puede ser negativo.");
            boolean seRecupera = recuperables.contains(codigo);
            vistaImpuestos.add(new TaxView(codigo, limpio(t.name()), t.rate(), t.base() != null ? money(t.base()) : null,
                    monto, seRecupera));
            impuestos = impuestos.add(monto);
            if (seRecupera) recuperable = recuperable.add(monto);
            if ("IVA".equals(codigo)) iva = nz(iva).add(monto);
        }
        BigDecimal noRecuperable = impuestos.subtract(recuperable);

        // Renglones: importes
        List<Line> lineas = req.lines();
        List<BigDecimal> importes = new ArrayList<>();
        BigDecimal sumaRenglones = BigDecimal.ZERO;
        for (Line l : lineas) {
            BigDecimal imp = PurchaseRegistrationRules.lineTotal(l);
            importes.add(imp);
            sumaRenglones = sumaRenglones.add(imp);
        }
        BigDecimal totalImpreso = req.total() != null ? money(req.total()) : null;
        boolean incluyen = PurchaseRegistrationRules.pricesIncludeTax(req.pricesIncludeTax(), sumaRenglones, impuestos,
                totalImpreso, lineas.size());
        BigDecimal esperado = PurchaseRegistrationRules.expectedTotal(sumaRenglones, impuestos, incluyen);
        BigDecimal total = totalImpreso != null ? totalImpreso : esperado;
        if (total.signum() <= 0) errores.add("El total de la factura debe ser mayor que cero.");
        if (esperado.subtract(total).abs().compareTo(PurchaseRegistrationRules.tolerance(lineas.size())) > 0) {
            errores.add("Los renglones suman Q " + esperado.toPlainString() + " y la factura dice Q "
                    + total.toPlainString() + ": revise cantidades, precios o el total.");
        }
        BigDecimal tasa = taxes.rate();
        if (iva != null) {
            BigDecimal ivaEsperado = PurchaseRegistrationRules.ivaDifference(iva, sumaRenglones, tasa, incluyen);
            if (ivaEsperado != null) {
                avisos.add("El IVA de la factura (Q " + iva.toPlainString() + ") no es el " + tasa.stripTrailingZeros().toPlainString()
                        + " % de los renglones (Q " + ivaEsperado.toPlainString() + "). Puede haber renglones exentos: revíselo.");
            }
        } else if (impuestos.signum() == 0) {
            avisos.add("La factura no trae IVA desglosado: no habrá crédito fiscal (¿pequeño contribuyente?).");
        }
        boolean costoConImpuesto = ajuste(KEY_COST_INCLUDES_TAX).map(v -> v.trim().equalsIgnoreCase("true")).orElse(false);

        // Renglones: producto, costo y lotes
        List<LineView> vistaLineas = new ArrayList<>();
        BigDecimal costoInventario = BigDecimal.ZERO;
        for (int i = 0; i < lineas.size(); i++) {
            Line l = lineas.get(i);
            int n = i + 1;
            List<String> problemas = new ArrayList<>();
            BigDecimal cantidad = nz(l.quantity());
            BigDecimal importe = importes.get(i);
            if (cantidad.signum() <= 0) problemas.add("La cantidad debe ser mayor que cero.");
            if (importe.signum() < 0) problemas.add("El importe no puede ser negativo.");

            boolean omitir = Boolean.TRUE.equals(l.skip());
            Product producto = null;
            String accion;
            String control = "none";
            if (omitir) {
                accion = "skip";
            } else if (l.productId() != null) {
                producto = products.findByIdAndCompanyId(l.productId(), companyId).orElse(null);
                if (producto == null) {
                    accion = "missing";
                    problemas.add("El producto elegido ya no existe.");
                } else {
                    accion = "existing";
                    control = producto.getLotControl() != null ? producto.getLotControl() : "none";
                }
            } else if (l.newProduct() != null && limpio(l.newProduct().name()) != null) {
                accion = "new";
                control = PurchaseRegistrationRules.lotControlFor(l.lot(), l.expiry());
            } else {
                accion = "missing";
                problemas.add("Elija el producto, márquelo para crearlo u omítalo.");
            }

            BigDecimal costo = null;
            if (!omitir && cantidad.signum() > 0) {
                costo = PurchaseRegistrationRules.unitCost(importe, cantidad, sumaRenglones, recuperable, noRecuperable,
                        incluyen, costoConImpuesto);
                costoInventario = costoInventario.add(costo.multiply(cantidad));
            }
            if (!"none".equals(control) && !omitir) {
                if (limpio(l.lot()) == null) problemas.add("Este producto maneja lotes: indique el lote.");
                if ("lot_expiry".equals(control) && l.expiry() == null) problemas.add("Indique el vencimiento del lote.");
            }
            if (producto != null && Boolean.FALSE.equals(producto.getTracksStock())) {
                // No falla: solo se anota la compra y el costo, no hay existencias que mover.
                avisos.add("Renglón " + n + ": " + producto.getName() + " no lleva existencias; no se moverá la bodega.");
            }
            for (String p : problemas) errores.add("Renglón " + n + ": " + p);

            String nombre = producto != null ? producto.getName()
                    : "new".equals(accion) ? l.newProduct().name().trim() : null;
            String unidad = producto != null ? producto.getUnit()
                    : "new".equals(accion) ? limpio(l.newProduct().unit()) : null;
            vistaLineas.add(new LineView(i, producto != null ? producto.getId() : null, nombre,
                    producto != null ? producto.getSku() : null, unidad, accion, limpio(l.description()),
                    limpio(l.supplierCode()), cantidad, PurchaseRegistrationRules.unitPrice(l, importe),
                    l.discount(), importe, costo, control, limpio(l.lot()), l.expiry(), problemas));
        }
        if (vistaLineas.stream().allMatch(x -> "skip".equals(x.action()))) {
            avisos.add("Ningún renglón entra a bodega: solo se registrará la cuenta por pagar.");
        }
        if (sucursal == null && vistaLineas.stream().anyMatch(x -> !"skip".equals(x.action()))) {
            errores.add("Elija la sucursal donde entra la mercadería.");
        }

        Preview vista = new Preview(vistaProveedor, documento, limpio(req.felAuthorization()), fecha, vence,
                sucursal != null ? new BranchView(sucursal.getId(), sucursal.getName()) : null,
                sucursales.stream().map(b -> new BranchView(b.getId(), b.getName())).toList(),
                incluyen, costoConImpuesto, vistaLineas, vistaImpuestos, money(sumaRenglones),
                money(total.subtract(impuestos)), money(impuestos), money(total), money(costoInventario),
                duplicada, req.attachmentId(), List.copyOf(errores), List.copyOf(avisos), errores.isEmpty());
        return new Calculo(vista, proveedor);
    }

    private Optional<String> ajuste(String clave) {
        return settings.findByCompanyIdAndSettingKey(tenant.getCompanyId(), clave)
                .map(s -> s.getSettingValue())
                .filter(v -> v != null && !v.isBlank());
    }

    private String aJson(List<TaxView> lista) {
        try {
            return json.writeValueAsString(lista);
        } catch (IOException e) {
            throw new IllegalStateException("No se pudo guardar el desglose de impuestos", e);
        }
    }

    private static String limpio(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
