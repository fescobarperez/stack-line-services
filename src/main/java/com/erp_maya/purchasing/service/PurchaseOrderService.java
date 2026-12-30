package com.erp_maya.purchasing.service;

import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.partner.repository.SupplierRepository;
import com.erp_maya.purchasing.domain.PurchaseOrder;
import com.erp_maya.purchasing.domain.PurchaseOrderItem;
import com.erp_maya.purchasing.dto.PurchaseOrderDtos;
import com.erp_maya.purchasing.repository.PurchaseOrderRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.sequence.service.DocumentSequenceService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Singleton
public class PurchaseOrderService {

    private final PurchaseOrderRepository orders;
    private final ProductRepository products;
    private final SupplierRepository suppliers;
    private final BranchRepository branches;
    private final StockService stockService;
    private final UserRepository users;
    private final PostingService posting;
    private final DocumentSequenceService sequences;
    private final TenantContext tenant;

    public PurchaseOrderService(PurchaseOrderRepository orders, ProductRepository products,
                                SupplierRepository suppliers, BranchRepository branches,
                                StockService stockService, UserRepository users, PostingService posting,
                                DocumentSequenceService sequences, TenantContext tenant) {
        this.orders = orders;
        this.products = products;
        this.suppliers = suppliers;
        this.branches = branches;
        this.stockService = stockService;
        this.users = users;
        this.posting = posting;
        this.sequences = sequences;
        this.tenant = tenant;
    }

    @Transactional
    public Page<PurchaseOrderDtos.Response> list(Pageable pageable) {
        return orders.findByCompanyIdOrderByOrderDateDescAndIdDesc(tenant.getCompanyId(), pageable)
                .map(PurchaseOrderService::toResponse);
    }

    @Transactional
    public PurchaseOrderDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public PurchaseOrderDtos.Response create(PurchaseOrderDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        PurchaseOrder po = new PurchaseOrder();
        po.setCompanyId(companyId);
        po.setDocNumber(req.docNumber() != null && !req.docNumber().isBlank()
                ? req.docNumber() : sequences.next(DocumentSequenceService.Numbered.PURCHASE_ORDER,
                        n -> orders.existsByCompanyIdAndDocNumber(companyId, n)));
        po.setOrderDate(req.orderDate());
        po.setNotes(req.notes());
        // Imputar la OC a un proyecto la cuenta como comprometido hasta que
        // se facture; la factura es la que pasa a ejecutado.
        po.setProjectId(req.projectId());
        po.setStatus("pending");
        if (req.supplierId() != null) {
            suppliers.findByIdAndCompanyId(req.supplierId(), companyId).ifPresent(po::setSupplier);
        }
        if (req.branchId() != null) {
            branches.findByIdAndCompanyId(req.branchId(), companyId).ifPresent(po::setBranch);
        }

        BigDecimal total = BigDecimal.ZERO;
        for (PurchaseOrderDtos.ItemRequest ir : req.items()) {
            Product product = products.findByIdAndCompanyId(ir.productId(), companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Producto " + ir.productId() + " no encontrado"));
            PurchaseOrderItem item = new PurchaseOrderItem();
            item.setProduct(product);
            item.setQtyOrdered(ir.qtyOrdered());
            item.setQtyReceived(BigDecimal.ZERO);
            item.setUnitCost(ir.unitCost());
            po.addItem(item);
            total = total.add(ir.qtyOrdered().multiply(ir.unitCost()));
        }
        po.setTotal(total);
        return toResponse(orders.save(po));
    }

    /**
     * Cancela una orden pendiente. Sólo se permite si no tiene recepciones: una vez
     * que entró mercancía al kardex, revertirla es una devolución, no una cancelación.
     */
    @Transactional
    public PurchaseOrderDtos.Response cancel(Long id) {
        PurchaseOrder po = find(id);
        if ("cancelled".equals(po.getStatus())) {
            throw new IllegalStateException("La orden ya está cancelada.");
        }
        if ("received".equals(po.getStatus())) {
            throw new IllegalStateException("La orden ya fue recibida por completo; no puede cancelarse.");
        }
        boolean anyReceived = po.getItems().stream()
                .anyMatch(i -> i.getQtyReceived().compareTo(BigDecimal.ZERO) > 0);
        if (anyReceived) {
            throw new IllegalStateException(
                    "La orden tiene mercancía recibida; registre una devolución en lugar de cancelarla.");
        }
        po.setStatus("cancelled");
        return toResponse(orders.update(po));
    }

    /**
     * Recibe la orden (total o parcial): entra stock al kardex, actualiza costos y
     * estado, y lleva la entrada a contabilidad.
     */
    @Transactional
    public PurchaseOrderDtos.Response receive(Long id, PurchaseOrderDtos.ReceiveRequest req, @Nullable Long userId) {
        PurchaseOrder po = find(id);
        if ("cancelled".equals(po.getStatus())) {
            throw new IllegalStateException("La orden " + po.getDocNumber() + " está cancelada: no puede recibir mercadería.");
        }
        User user = userId == null ? null : users.findByIdAndCompanyId(userId, tenant.getCompanyId()).orElse(null);
        List<StockMovement> entradas = new ArrayList<>();
        BigDecimal costo = BigDecimal.ZERO;
        Map<Long, BigDecimal> requested = new HashMap<>();
        Map<Long, List<PurchaseOrderDtos.ReceiptLot>> lotesPorRenglon = new HashMap<>();
        if (req != null && req.items() != null) {
            for (PurchaseOrderDtos.ReceiptItem ri : req.items()) {
                requested.put(ri.itemId(), ri.quantity());
                if (ri.lots() != null && !ri.lots().isEmpty()) lotesPorRenglon.put(ri.itemId(), ri.lots());
            }
        }
        Long proveedor = po.getSupplier() != null ? po.getSupplier().getId() : null;

        stockService.lock(po.getItems().stream().filter(i -> i.getProduct() != null).map(i -> i.getProduct().getId()).toList());
        for (PurchaseOrderItem item : po.getItems()) {
            BigDecimal pending = item.getQtyOrdered().subtract(item.getQtyReceived());
            BigDecimal delta = requested.isEmpty() ? pending : requested.getOrDefault(item.getId(), BigDecimal.ZERO);
            if (delta.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            // No se puede recibir más de lo ordenado: entraría stock fantasma al kardex.
            if (delta.compareTo(pending) > 0) {
                throw new IllegalStateException("El renglón " + item.getId() + " sólo tiene " + pending
                        + " unidad(es) pendiente(s); no se pueden recibir " + delta + ".");
            }
            // La orden se captura como viene la factura del proveedor —1 paquete
            // a Q25— pero la bodega guarda tornillos. Aquí se traduce: la
            // cantidad se multiplica por el factor y el costo se divide entre él.
            Product product = item.getProduct();
            BigDecimal factor = product != null ? product.purchaseFactorOrOne() : BigDecimal.ONE;
            BigDecimal qtyStock = delta.multiply(factor);
            BigDecimal costPerStockUnit = item.getUnitCost()
                    .divide(factor, 6, RoundingMode.HALF_UP);

            // Lo que lleva existencias recalcula su promedio al moverse (StockService);
            // lo demás solo recuerda lo que costó esta vez.
            if (StockService.tracksStock(product)) {
                costo = costo.add(delta.multiply(item.getUnitCost()));
            } else if (product != null) {
                product.setAvgCost(costPerStockUnit.setScale(4, RoundingMode.HALF_UP));
            }
            if (product != null && product.usesLots()) {
                // Con lotes, lo que entra se reparte en los lotes que trae la factura.
                List<PurchaseOrderDtos.ReceiptLot> lotes = lotesPorRenglon.get(item.getId());
                if (lotes == null) {
                    throw new IllegalStateException(product.getName() + " maneja lotes: indica el lote"
                            + (product.requiresExpiry() ? " y el vencimiento" : "") + " de lo que recibes.");
                }
                BigDecimal suma = lotes.stream().map(PurchaseOrderDtos.ReceiptLot::quantity)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                if (suma.compareTo(delta) != 0 || lotes.stream().anyMatch(l -> l.quantity().signum() <= 0)) {
                    throw new IllegalStateException("Los lotes de " + product.getName() + " suman "
                            + suma.stripTrailingZeros().toPlainString() + " y se reciben "
                            + delta.stripTrailingZeros().toPlainString() + ": deben coincidir, con cantidades mayores a cero.");
                }
                for (PurchaseOrderDtos.ReceiptLot l : lotes) {
                    entradas.addAll(stockService.move(product, po.getBranch(), user, "reception",
                            l.quantity().multiply(factor), "purchase", po.getDocNumber(),
                            new StockService.LotRef(null, l.code(), l.expiry(), proveedor), null, costPerStockUnit));
                }
            } else {
                entradas.addAll(stockService.move(product, po.getBranch(), user, "reception", qtyStock,
                        "purchase", po.getDocNumber(), null, null, costPerStockUnit));
            }
            item.setQtyReceived(item.getQtyReceived().add(delta));
        }

        boolean allReceived = po.getItems().stream()
                .allMatch(i -> i.getQtyReceived().compareTo(i.getQtyOrdered()) >= 0);
        boolean anyReceived = po.getItems().stream()
                .anyMatch(i -> i.getQtyReceived().compareTo(BigDecimal.ZERO) > 0);
        po.setStatus(allReceived ? "received" : anyReceived ? "partial" : po.getStatus());
        contabilizar(po, entradas, costo.setScale(2, RoundingMode.HALF_UP));
        return toResponse(orders.update(po));
    }

    /**
     * La mercadería entra al inventario contra la cuenta puente, que salda la
     * factura del proveedor cuando llega (PayableService). El origen es el primer
     * movimiento de esta recepción: una orden puede recibirse en varias partes.
     */
    private void contabilizar(PurchaseOrder po, List<StockMovement> entradas, BigDecimal costo) {
        if (entradas.isEmpty() || costo.signum() == 0) return;
        String proveedor = po.getSupplier() != null ? po.getSupplier().getName() : null;
        posting.postCase(PostingCase.COMPRA_RECEPCION, "purchase_reception", entradas.get(0).getId(), LocalDate.now(),
                "Entrada de mercadería " + po.getDocNumber() + (proveedor == null ? "" : " · " + proveedor),
                po.getDocNumber(), proveedor, Map.of("costo", costo), null, null);
    }

    private PurchaseOrder find(Long id) {
        return orders.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Orden de compra " + id + " no encontrada"));
    }

    private static PurchaseOrderDtos.Response toResponse(PurchaseOrder po) {
        var items = po.getItems().stream().map(i -> new PurchaseOrderDtos.ItemResponse(
                i.getId(), i.getProduct() != null ? i.getProduct().getId() : null,
                i.getProduct() != null ? i.getProduct().getSku() : null,
                i.getProduct() != null ? i.getProduct().getName() : null,
                i.getQtyOrdered(), i.getQtyReceived(), i.getUnitCost(),
                i.getProduct() != null && i.getProduct().getLotControl() != null
                        ? i.getProduct().getLotControl() : "none")).toList();
        return new PurchaseOrderDtos.Response(po.getId(), po.getDocNumber(),
                po.getSupplier() != null ? po.getSupplier().getId() : null,
                po.getSupplier() != null ? po.getSupplier().getName() : null,
                po.getBranch() != null ? po.getBranch().getId() : null,
                po.getBranch() != null ? po.getBranch().getName() : null,
                po.getProjectId(),
                po.getOrderDate(), po.getTotal(), po.getStatus(), po.getNotes(), items);
    }
}
