package com.erp_maya.project.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.costcenter.domain.CostCenter;
import com.erp_maya.costcenter.repository.CostCenterRepository;
import com.erp_maya.sequence.service.DocumentSequenceService;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.inventory.domain.ProductStock;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.repository.ProductStockRepository;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.domain.ProjectCost;
import com.erp_maya.project.domain.ProjectMaterial;
import com.erp_maya.project.domain.ProjectQuote;
import com.erp_maya.project.dto.ProjectDtos;
import com.erp_maya.project.repository.ProjectMaterialRepositories.Materials;
import com.erp_maya.project.repository.ProjectQuoteRepository;
import com.erp_maya.project.repository.ProjectRepositories.Costs;
import com.erp_maya.project.repository.ProjectRepositories.Projects;
import com.erp_maya.payable.repository.PurchaseInvoiceRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.purchasing.repository.PurchaseOrderRepository;
import com.erp_maya.receivable.domain.Payment;
import com.erp_maya.receivable.repository.PaymentRepository;
import com.erp_maya.quote.repository.QuoteChargeRepository;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.quote.repository.QuoteRepository;
import com.erp_maya.quote.dto.QuoteChargeDtos;
import com.erp_maya.quote.service.QuoteChargeService;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;
import java.util.Map;

/**
 * Proyectos y su rentabilidad.
 *
 * El seguimiento son cuatro cifras, no una:
 *   contratado    lo que se vendió, congelado al convertir la cotización
 *   ejecutado     costo real ya incurrido (compras, materia prima, mano de obra)
 *   comprometido  pedido y aún no facturado — lo que ya te vas a gastar
 *   cobrado       adelantos y pagos recibidos
 *
 * El margen proyectado descuenta también lo comprometido: con una sola cifra
 * de gasto el sobrecosto se ve cuando ya ocurrió.
 */
@Singleton
public class ProjectService {

    private final Projects projects;
    private final Costs costs;
    private final Materials projectMaterials;
    private final QuoteRepository quotes;
    private final ProjectQuoteRepository projectQuotes;
    private final QuoteChargeRepository quoteChargeRepository;
    private final QuoteChargeService quoteCharges;
    private final ClientRepository clients;
    private final PaymentRepository payments;
    private final PurchaseOrderRepository purchaseOrders;
    private final PurchaseInvoiceRepository purchaseInvoices;
    private final SaleRepository sales;
    private final ProductRepository products;
    private final BranchRepository branches;
    private final ProductStockRepository stock;
    private final StockService stockService;
    private final UserRepository users;
    private final AuthorizationGate gate;
    private final PostingService posting;
    private final CostCenterRepository costCenters;
    private final ProjectExpenseService expenses;
    private final TenantContext tenant;

    private final DocumentSequenceService sequences;

    public ProjectService(Projects projects, Costs costs, Materials projectMaterials, QuoteRepository quotes,
                          ProjectQuoteRepository projectQuotes,
                          QuoteChargeRepository quoteChargeRepository,
                          QuoteChargeService quoteCharges,
                          ClientRepository clients, PaymentRepository payments,
                          PurchaseOrderRepository purchaseOrders,
                          PurchaseInvoiceRepository purchaseInvoices, SaleRepository sales,
                          ProductRepository products, BranchRepository branches,
                          ProductStockRepository stock, StockService stockService,
                          UserRepository users, AuthorizationGate gate,
                          PostingService posting,
                          DocumentSequenceService sequences,
                          CostCenterRepository costCenters, ProjectExpenseService expenses,
                          TenantContext tenant) {
        this.expenses = expenses;
        this.sequences = sequences;
        this.costCenters = costCenters;
        this.projects = projects;
        this.costs = costs;
        this.projectMaterials = projectMaterials;
        this.quotes = quotes;
        this.projectQuotes = projectQuotes;
        this.quoteChargeRepository = quoteChargeRepository;
        this.quoteCharges = quoteCharges;
        this.clients = clients;
        this.payments = payments;
        this.purchaseOrders = purchaseOrders;
        this.purchaseInvoices = purchaseInvoices;
        this.sales = sales;
        this.products = products;
        this.branches = branches;
        this.stock = stock;
        this.stockService = stockService;
        this.users = users;
        this.gate = gate;
        this.posting = posting;
        this.tenant = tenant;
    }

    @Transactional
    public List<ProjectDtos.Response> list() {
        return projects.findByCompanyIdOrderByIdDesc(tenant.getCompanyId())
                .stream().map(p -> toResponse(p, false)).toList();
    }

    /**
     * Costo contra contratado de los proyectos abiertos, para avisar antes de
     * que se pasen. Los mismos números de la pantalla; sin contratado no hay
     * contra qué comparar y no sale. Solo lee: usa el total guardado de la
     * cotización, porque pedir su resumen lo recalcula y lo vuelve a guardar.
     */
    @Transactional
    public List<ProjectDtos.CostProgress> costProgress() {
        return projects.findByCompanyIdOrderByIdDesc(tenant.getCompanyId()).stream()
                .filter(p -> "open".equals(p.getStatus()))
                .map(p -> new ProjectDtos.CostProgress(p.getId(), p.getCode(), p.getName(), p.getCurrency(),
                        contracted(p, Quote::getTotal), realExecutedCost(p)))
                .filter(x -> x.contracted().signum() > 0).toList();
    }

    @Transactional
    public ProjectDtos.Response get(Long id) {
        return toResponse(find(id), true);
    }

    @Transactional
    public ProjectDtos.Response create(ProjectDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        Project p = new Project();
        p.setCompanyId(companyId);
        p.setClientId(requireClient(req.clientId()).getId());
        p.setCode(req.code() != null && !req.code().isBlank() ? req.code().trim() : nextCode(companyId));
        p.setName(req.name().trim());
        p.setCostCenterId(centro(req.costCenterId()));
        p.setContractedAmount(req.contractedAmount() != null ? req.contractedAmount() : BigDecimal.ZERO);
        if (req.currency() != null && !req.currency().isBlank()) p.setCurrency(req.currency());
        p.setStartDate(req.startDate() != null ? req.startDate() : LocalDate.now());
        p.setEndDate(req.endDate());
        p.setNotes(req.notes());
        // Nace en borrador: un proyecto creado a mano no tiene el respaldo
        // comercial de una cotización aprobada, y hasta ahora podía empezar a
        // consumir bodega y acumular costos sin que nadie lo autorizara.
        p.setStatus("draft");
        return toResponse(projects.save(p), true);
    }

    /**
     * El centro de costo al que se cargan sus ventas, compras y consumos. Vale de aquí
     * en adelante: las partidas que ya se asentaron conservan el que tenían.
     */
    @Transactional
    public ProjectDtos.Response setCostCenter(Long id, Long costCenterId) {
        Project p = find(id);
        if ("closed".equals(p.getStatus())) {
            throw new IllegalStateException("El proyecto " + p.getCode() + " ya está cerrado.");
        }
        p.setCostCenterId(centro(costCenterId));
        return toResponse(projects.update(p), true);
    }

    /** El mismo centro si sigue activo, o ninguno: la copia de un proyecto viejo no hereda uno desactivado. */
    @Transactional
    public Long activeCostCenter(@Nullable Long id) {
        return id == null ? null : costCenters.findByIdAndCompanyId(id, tenant.getCompanyId())
                .filter(c -> !Boolean.FALSE.equals(c.getActive())).map(CostCenter::getId).orElse(null);
    }

    /** Un centro de la empresa y activo: el desactivado ya no recibe movimientos. */
    private Long centro(@Nullable Long id) {
        if (id == null) return null;
        CostCenter c = costCenters.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Centro de costo " + id + " no encontrado"));
        if (Boolean.FALSE.equals(c.getActive())) {
            throw new IllegalStateException("El centro de costo " + c.getCode() + " · " + c.getName() + " está desactivado.");
        }
        return id;
    }

    @Transactional
    public ProjectDtos.Response addCost(Long projectId, ProjectDtos.CostRequest req, Long userId) {
        Project p = find(projectId);
        if (!"open".equals(p.getStatus())) {
            throw new IllegalStateException("El proyecto está " + p.getStatus() + "; no admite cargos");
        }
        if (!List.of("purchase", "material", "labor", "other").contains(req.source())) {
            throw new IllegalStateException("Origen de costo no válido: " + req.source());
        }
        Long autorizacion = autorizarCargo(p, req.amount(), req.authorizationId());
        ProjectCost c = new ProjectCost();
        c.setCompanyId(p.getCompanyId());
        c.setProjectId(p.getId());
        c.setSource(req.source());
        c.setRefId(req.refId());
        c.setDescription(req.description());
        c.setAmount(req.amount());
        c.setCostDate(req.costDate() != null ? req.costDate() : LocalDate.now());
        c.setCreatedBy(userId);
        c.setAuthorizationId(autorizacion);
        c = costs.save(c);
        if (req.paidWith() != null) {
            expenses.contabilizar(p, c, req);
            costs.update(c);
        }
        return toResponse(p, true);
    }

    /**
     * Consume materia prima de bodega y lo carga al proyecto.
     *
     * El costo se toma del promedio del artículo (o de su costo estándar si no
     * hay promedio calculado) en el momento del consumo, no de la compra: si se
     * imputara la compra, el primer proyecto cargaría con el lote entero y los
     * siguientes consumirían gratis.
     */
    @Transactional
    public ProjectDtos.Response consumeMaterial(Long projectId, ProjectDtos.ConsumeRequest req, Long userId) {
        Long companyId = tenant.getCompanyId();
        Project p = find(projectId);
        if (!"open".equals(p.getStatus())) {
            throw new IllegalStateException("El proyecto está " + p.getStatus() + "; no admite consumos");
        }
        if (req.quantity() == null || req.quantity().signum() <= 0) {
            throw new IllegalStateException("La cantidad debe ser mayor a cero");
        }
        if (req.productId() != null) stockService.lock(List.of(req.productId()));
        Product product = products.findByIdAndCompanyId(req.productId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Artículo " + req.productId() + " no encontrado"));
        if ("service".equals(product.getItemType()) || Boolean.FALSE.equals(product.getTracksStock())) {
            throw new IllegalStateException(
                    "Un servicio no se consume de bodega; regístralo como mano de obra");
        }
        Branch branch = branches.findByIdAndCompanyId(req.branchId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Sucursal " + req.branchId() + " no encontrada"));

        // Sin lotes, applyMovement no valida existencias: sin esto el stock
        // quedaría negativo. Con lotes, cuenta lo que el FEFO puede tomar.
        BigDecimal onHand = stockService.available(product, branch, req.batch());
        if (onHand.compareTo(req.quantity()) < 0) {
            throw new IllegalStateException("Existencias insuficientes de " + product.getName()
                    + ": hay " + onHand + " y se piden " + req.quantity());
        }

        BigDecimal unitCost = product.getAvgCost() != null && product.getAvgCost().signum() > 0
                ? product.getAvgCost()
                : (product.getCost() != null ? product.getCost() : BigDecimal.ZERO);
        BigDecimal amount = unitCost.multiply(req.quantity()).setScale(2, RoundingMode.HALF_UP);
        Long autorizacion = autorizarCargo(p, amount, req.authorizationId());

        // Con lotes la salida puede repartirse en varios movimientos, uno por lote.
        List<StockMovement> salidas = stockService.move(product, branch, usuario(userId), "project_consumption",
                req.quantity().negate(), "project", p.getCode(), StockService.LotRef.ofCode(req.batch()));

        // El material que sale de bodega deja de ser inventario y pasa a ser
        // costo del proyecto. Sin este asiento, el balance seguiría mostrando
        // como existencias algo que ya se gastó.
        //
        //   Costo de ventas   débito   al costo promedio
        //   Inventario                 crédito
        //
        // Va al costo del proyecto vía su centro de costo, que es lo que
        // permite filtrar el gasto por obra en los reportes contables.
        posting.postCase(PostingCase.PROYECTO_CONSUMO, "project_consumption", salidas.get(0).getId(), LocalDate.now(),
                "Consumo " + product.getName() + " × " + unidades(req.quantity())
                        + " · " + p.getCode(),
                p.getCode(), null, Map.of("costo", amount), null, p.getCostCenterId());

        // Un gasto por movimiento: así lo que sobre se devuelve al lote del que salió.
        // El último lleva lo que falte, para que sumen lo mismo que la partida.
        BigDecimal falta = amount;
        for (int i = 0; i < salidas.size(); i++) {
            StockMovement m = salidas.get(i);
            BigDecimal cantidad = m.getQuantity().negate();
            BigDecimal monto = i == salidas.size() - 1 ? falta
                    : unitCost.multiply(cantidad).setScale(2, RoundingMode.HALF_UP);
            falta = falta.subtract(monto);

            ProjectCost c = new ProjectCost();
            c.setCompanyId(companyId);
            c.setProjectId(p.getId());
            c.setSource("material");
            c.setRefId(m.getId());
            c.setQuantity(cantidad);
            c.setDescription(product.getName() + " × " + unidades(cantidad)
                    + (m.getLot() != null ? " · lote " + m.getLot().getCode() : "")
                    + (req.notes() != null && !req.notes().isBlank() ? " · " + req.notes() : ""));
            c.setAmount(monto);
            c.setCostDate(LocalDate.now());
            c.setCreatedBy(userId);
            c.setAuthorizationId(autorizacion);
            costs.save(c);
        }
        descontarDelPlan(p, product.getId(), req.quantity());
        return toResponse(p, true);
    }

    /**
     * Devuelve a bodega el material que el proyecto no usó: todo lo del gasto o
     * una parte. Regresa a su bodega y su lote al costo con que salió, con la
     * partida del consumo al revés, y el proyecto deja de cargar con él.
     */
    @Transactional
    public ProjectDtos.Response returnMaterial(Long projectId, Long costId, BigDecimal quantity, Long userId) {
        costs.lockFor(tenant.getCompanyId(), costId);
        ProjectCost c = findCost(projectId, costId);
        Project p = find(projectId);
        if (!"open".equals(p.getStatus())) {
            throw new IllegalStateException("El proyecto ya no está abierto: su material no se puede devolver");
        }
        if (c.getQuantity() == null) {
            throw new IllegalStateException("Este gasto no salió de bodega: no tiene material que devolver");
        }
        BigDecimal cantidad = quantity.setScale(3, RoundingMode.HALF_UP);   // como la guarda el kárdex
        if (cantidad.signum() <= 0) {
            throw new IllegalStateException("La cantidad debe ser mayor a cero");
        }
        if (cantidad.compareTo(c.getQuantity()) > 0) {
            throw new IllegalStateException("De este gasto quedan " + unidades(c.getQuantity())
                    + " por devolver y se piden " + unidades(cantidad));
        }

        // La parte del gasto que se va, de lo que queda en él: así lo último que regresa
        // se lleva también los centavos que haya dejado el redondeo.
        BigDecimal monto = c.getAmount().multiply(cantidad).divide(c.getQuantity(), 2, RoundingMode.HALF_UP);
        StockMovement salida = salidasDe(List.of(c)).get(c.getRefId());
        // Antes de la 125 el kárdex no guardaba el costo: se toma el que se cargó al proyecto.
        BigDecimal costo = salida.getUnitCost() != null ? salida.getUnitCost()
                : c.getAmount().divide(c.getQuantity(), 6, RoundingMode.HALF_UP);
        Product product = salida.getProduct();
        StockMovement entrada = stockService.returnPart(salida, cantidad, costo, "project_return", usuario(userId));
        posting.postCase(PostingCase.PROYECTO_CONSUMO, "project_return", entrada.getId(), LocalDate.now(),
                "Devolución a bodega " + product.getName() + " × " + unidades(cantidad) + " · " + p.getCode(),
                p.getCode(), null, Map.of("costo", monto.negate()), null, p.getCostCenterId());

        if (cantidad.compareTo(c.getQuantity()) == 0) {
            costs.delete(c);
        } else {
            c.setQuantity(c.getQuantity().subtract(cantidad));
            c.setAmount(c.getAmount().subtract(monto));
            costs.update(c);
        }
        devolverAlPlan(p, product.getId());
        return toResponse(p, true);
    }

    /**
     * Lo consumido deja de estar pendiente en el plan de materiales. Sin esto el
     * margen proyectado lo restaría dos veces: como gasto y como material por gastar.
     */
    private void descontarDelPlan(Project p, Long productId, BigDecimal cantidad) {
        BigDecimal queda = cantidad;
        for (ProjectMaterial m : projectMaterials.findByCompanyIdAndProjectIdOrderByIdAsc(p.getCompanyId(), p.getId())) {
            if (!productId.equals(m.getProductId())) continue;
            BigDecimal pendiente = m.getQuantityPlanned().subtract(m.getQuantityConsumed()).max(BigDecimal.ZERO);
            BigDecimal descuento = queda.min(pendiente);
            if (descuento.signum() <= 0) continue;
            m.setQuantityConsumed(m.getQuantityConsumed().add(descuento));
            projectMaterials.update(m);
            queda = queda.subtract(descuento);
        }
    }

    /**
     * Lo devuelto vuelve a estar pendiente en el plan. Lo que se había consumido por
     * encima de lo planificado, no: eso nunca se descontó de él.
     */
    private void devolverAlPlan(Project p, Long productId) {
        List<ProjectCost> gastos = costs.findByProjectIdOrderByCostDateDesc(p.getId());
        Map<Long, StockMovement> salidas = salidasDe(gastos);
        BigDecimal enElProyecto = gastos.stream()
                .filter(c -> c.getQuantity() != null && productId.equals(salidas.get(c.getRefId()).getProduct().getId()))
                .map(ProjectCost::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        List<ProjectMaterial> plan = projectMaterials
                .findByCompanyIdAndProjectIdOrderByIdAsc(p.getCompanyId(), p.getId()).stream()
                .filter(m -> productId.equals(m.getProductId())).toList();
        BigDecimal sobra = plan.stream().map(ProjectMaterial::getQuantityConsumed)
                .reduce(BigDecimal.ZERO, BigDecimal::add).subtract(enElProyecto);
        for (ProjectMaterial m : plan.reversed()) {
            BigDecimal regresa = sobra.min(m.getQuantityConsumed());
            if (regresa.signum() <= 0) continue;
            m.setQuantityConsumed(m.getQuantityConsumed().subtract(regresa));
            projectMaterials.update(m);
            sobra = sobra.subtract(regresa);
        }
    }

    /**
     * Borra un gasto registrado a mano y devuelve lo que movió en contabilidad y en el
     * banco. El que viene de bodega o de una factura de
     * proveedor no: quitarlo de aquí no devuelve el material ni reversa su partida.
     */
    @Transactional
    public void deleteCost(Long projectId, Long costId) {
        ProjectCost c = findCost(projectId, costId);
        if (c.getRefId() != null) {
            throw new IllegalStateException("purchase".equals(c.getSource())
                    ? "Este gasto viene de una factura de proveedor: no se puede borrar desde el proyecto"
                    : "Este gasto viene de una salida de bodega: para quitarlo, devuelve el material");
        }
        if (!"open".equals(find(projectId).getStatus())) {
            throw new IllegalStateException("El proyecto ya no está abierto: sus gastos no se pueden borrar");
        }
        expenses.deshacer(c);
        costs.delete(c);
    }

    /**
     * Cambia el estado. `note` solo se usa al cerrar, y solo hace falta cuando
     * queda costo sin facturar.
     */
    @Transactional
    public ProjectDtos.Response setStatus(Long id, String status, String note) {
        if (!List.of("draft", "open", "closed", "cancelled").contains(status)) {
            throw new IllegalStateException("Estado no válido: " + status);
        }
        Project p = find(id);

        if ("closed".equals(status)) {
            // Aquí es donde de verdad se obliga a facturar todo: no al abrir el
            // proyecto —eso le cobraría IVA al cliente por trabajo no hecho—
            // sino al liquidarlo. Cerrar con costo sin facturar es legítimo
            // (una garantía absorbida, un descuento pactado al final), pero es
            // plata gastada que no se le cobró a nadie: se exige decir por qué.
            BigDecimal executed = realExecutedCost(p);
            BigDecimal invoiced = totalInvoiced(p);
            if (invoiced.compareTo(executed) < 0
                    && (note == null || note.isBlank())) {
                throw new IllegalStateException(
                        "El proyecto tiene " + executed.subtract(invoiced) + " " + p.getCurrency()
                        + " de costo sin facturar (ejecutado " + executed + ", facturado " + invoiced
                        + "). Factura la diferencia o justifica el cierre.");
            }
            if (note != null && !note.isBlank()) p.setCloseNote(note.trim());
            if (p.getEndDate() == null) p.setEndDate(LocalDate.now());
        }

        p.setStatus(status);
        return toResponse(projects.update(p), true);
    }

    // ── Interno ──────────────────────────────────────────────────────────
    /**
     * Un cargo que lleve el proyecto sobre el umbral necesita autorización.
     *
     * El porcentaje incluye el cargo nuevo: es lo que consumiría de lo
     * contratado si se registra. Se mide con las cifras de la pantalla (las
     * cotizaciones aprobadas y sus cargos); antes miraba solo el campo del
     * proyecto, que en los que nacen de una cotización está en cero.
     */
    private @Nullable Long autorizarCargo(Project p, BigDecimal monto, @Nullable Long autorizacionId) {
        BigDecimal pct = porcentaje(p, realExecutedCost(p).add(monto));
        if (pct == null) return null;
        return gate.exigir(operacion("project_overrun", p, monto, pct, p.getCode()), autorizacionId,
                nivel -> "Este cargo llevaría el proyecto al " + AuthorizationGate.pct(pct)
                        + " de lo contratado y requiere autorización de " + nivel + ".");
    }

    /**
     * Facturar por encima de lo contratado necesita autorización.
     *
     * No es un bloqueo: facturar de más pasa legítimamente —una orden de cambio
     * que todavía no se refleja en el contratado—. Pero no debe pasar en
     * silencio, porque lo contratado es la referencia contra la que se mide el
     * margen del proyecto entero. Se evalúa contra lo ya facturado más este
     * documento, que es lo que quedaría si se emite.
     *
     * @return la autorización que usa el documento; null si no le hizo falta
     */
    @Transactional
    public @Nullable Long autorizarFactura(@Nullable Long projectId, BigDecimal total,
                                           @Nullable Long autorizacionId, String documento) {
        if (projectId == null) return null;
        Project p = find(projectId);
        BigDecimal pct = porcentaje(p, totalInvoiced(p).add(total));
        if (pct == null) return null;
        return gate.exigir(operacion("project_overbill", p, total, pct, documento), autorizacionId,
                nivel -> "Este documento llevaría lo facturado al " + AuthorizationGate.pct(pct)
                        + " de lo contratado del proyecto " + p.getCode() + " y requiere autorización de " + nivel + ".");
    }

    /** Qué parte de lo contratado es ese monto, en %. Null si el proyecto no tiene contratado. */
    private @Nullable BigDecimal porcentaje(Project p, BigDecimal monto) {
        BigDecimal contratado = contracted(p, Quote::getTotal);
        return contratado == null || contratado.signum() <= 0 ? null
                : monto.multiply(new BigDecimal("100")).divide(contratado, 3, RoundingMode.HALF_UP);
    }

    private static AuthorizationGate.Operacion operacion(String tipo, Project p, BigDecimal monto, BigDecimal pct, String documento) {
        return new AuthorizationGate.Operacion(tipo, monto, p.getCurrency(), pct, null, "projectId", p.getId(), documento);
    }

    private Client requireClient(Long clientId) {
        return clients.findByIdAndCompanyId(clientId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cliente " + clientId + " no encontrado"));
    }

    /**
     * Correlativo del proyecto.
     *
     * Antes era COUNT(*)+1, que repite código en cuanto se borra un proyecto y
     * choca contra uq_projects_code. La secuencia no cuenta filas: entrega el
     * siguiente y lo consume bajo FOR UPDATE.
     */
    private String nextCode(Long companyId) {
        return sequences.next("PRY", "A");
    }

    private ProjectCost findCost(Long projectId, Long costId) {
        ProjectCost c = costs.findByIdAndCompanyId(costId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Gasto " + costId + " no encontrado"));
        if (!c.getProjectId().equals(projectId)) {
            throw new IllegalStateException("El gasto no pertenece a este proyecto");
        }
        return c;
    }

    /** Las salidas de bodega que originaron unos gastos, por el id de su movimiento. */
    private Map<Long, StockMovement> salidasDe(List<ProjectCost> gastos) {
        List<Long> ids = gastos.stream().filter(c -> c.getQuantity() != null).map(ProjectCost::getRefId).toList();
        return ids.isEmpty() ? Map.of() : stockService.movementsById(ids);
    }

    private @Nullable User usuario(@Nullable Long userId) {
        return userId == null ? null : users.findByIdAndCompanyId(userId, tenant.getCompanyId()).orElse(null);
    }

    private static String unidades(BigDecimal cantidad) {
        return cantidad.stripTrailingZeros().toPlainString();
    }

    private Project find(Long id) {
        return projects.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Proyecto " + id + " no encontrado"));
    }

    /**
     * Costo realmente incurrido: cargos del proyecto —que ya incluyen el
     * material consumido a costo promedio— más los cargos de las cotizaciones
     * aprobadas.
     *
     * Existe para que la guarda de cierre y el margen reportado midan lo mismo:
     * antes la primera usaba solo project_costs y el segundo los materiales de
     * las cotizaciones, así que el sistema exigía facturar un número que en
     * pantalla nunca aparecía.
     */
    private BigDecimal realExecutedCost(Project p) {
        BigDecimal approvedCharges = projectQuotes
                .findByCompanyIdAndProjectId(p.getCompanyId(), p.getId()).stream()
                .map(link -> quotes.findByIdAndCompanyId(link.getQuoteId(), p.getCompanyId()).orElse(null))
                .filter(q -> q != null && approvedQuoteStatus(q.getStatus()))
                .map(this::costoDeCargos)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return total(costs.findByProjectIdOrderByCostDateDesc(p.getId())).add(approvedCharges);
    }

    /** Lo que suman los cargos de una cotización como costo del proyecto: sin IVA, como el resto. */
    private BigDecimal costoDeCargos(Quote q) {
        return quoteChargeRepository.findByCompanyIdAndQuoteIdOrderBySortOrderAsc(q.getCompanyId(), q.getId()).stream()
                .map(c -> QuoteChargeService.sinIva(c.getComputedAmount(), q))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Contratado = Σ del total de las cotizaciones APROBADAS/incluidas del
     * proyecto (la fuente de verdad es la cotización, no un campo estático).
     * Un borrador no es contratado todavía. Cae al campo del proyecto solo
     * si no hay ninguna cotización aprobada (compatibilidad / proyectos viejos).
     */
    private BigDecimal contracted(Project p, Function<Quote, BigDecimal> totalDe) {
        BigDecimal quotesContracted = projectQuotes
                .findByCompanyIdAndProjectId(p.getCompanyId(), p.getId()).stream()
                .map(link -> quotes.findByIdAndCompanyId(link.getQuoteId(), p.getCompanyId()).orElse(null))
                .filter(qq -> qq != null && approvedQuoteStatus(qq.getStatus()))
                .map(totalDe)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return quotesContracted.signum() > 0
                ? quotesContracted
                : (p.getContractedAmount() != null ? p.getContractedAmount() : BigDecimal.ZERO);
    }

    /** Costo incurrido: la suma de los cargos del proyecto. */
    private static BigDecimal total(List<ProjectCost> cargos) {
        return cargos.stream().map(ProjectCost::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Facturado al cliente. Suma `signedTotal` y no `total` (ver la 045): una
     * nota de crédito contra el proyecto resta sola, sin que nadie tenga que
     * acordarse del signo aquí.
     */
    private BigDecimal totalInvoiced(Project p) {
        return sales.findByCompanyIdAndProjectId(p.getCompanyId(), p.getId()).stream()
                .filter(x -> !"cancelled".equalsIgnoreCase(String.valueOf(x.getStatus())))
                .map(x -> x.getSignedTotal() != null ? x.getSignedTotal() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private ProjectDtos.Response toResponse(Project p, boolean withCosts) {
        List<ProjectMaterial> materialRows = projectMaterials
                .findByCompanyIdAndProjectIdOrderByIdAsc(p.getCompanyId(), p.getId());
        BigDecimal materialsCost = materialRows.stream()
                .map(this::plannedMaterialAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Separación por estado de la cotización del material (regla 6):
        //   aprobado  → materiales cuya cotización está aprobada: costo firme.
        //   tentativo → materiales en cotización no aprobada (borrador/enviada):
        //               base del margen estimado, aún no firme.
        //   sin cotización (quote_id == NULL) → no cuenta en ninguno: aún no es
        //               parte de ninguna oferta comercial.
        BigDecimal materialsCostApproved = BigDecimal.ZERO;
        BigDecimal materialsCostTentative = BigDecimal.ZERO;
        // Lo planificado que TODAVÍA no se ha consumido. Es lo único que puede
        // sumarse al costo sin contarlo dos veces: lo ya consumido vive en
        // project_costs a su costo real, no al del snapshot.
        BigDecimal pendingMaterial = BigDecimal.ZERO;
        java.util.Map<Long, Boolean> quoteApproved = new java.util.HashMap<>();
        for (ProjectMaterial m : materialRows) {
            pendingMaterial = pendingMaterial.add(pendingMaterialAmount(m));
            if (m.getQuoteId() == null) continue;
            boolean approved = quoteApproved.computeIfAbsent(m.getQuoteId(), qid ->
                    quotes.findByIdAndCompanyId(qid, p.getCompanyId())
                            .map(q -> approvedQuoteStatus(q.getStatus()))
                            .orElse(Boolean.FALSE));
            BigDecimal amt = plannedMaterialAmount(m);
            if (approved) materialsCostApproved = materialsCostApproved.add(amt);
            else materialsCostTentative = materialsCostTentative.add(amt);
        }
        // Cargos de cotización, separados por si la cotización está aprobada.
        // Los de un borrador no son costo firme: su ingreso tampoco cuenta en
        // `contracted`, y cargar el costo sin el ingreso hunde el margen de un
        // proyecto que solo tiene una propuesta sobre la mesa.
        BigDecimal approvedCharges = BigDecimal.ZERO;
        BigDecimal tentativeCharges = BigDecimal.ZERO;
        for (ProjectQuote link : projectQuotes.findByCompanyIdAndProjectId(p.getCompanyId(), p.getId())) {
            Quote cotizacion = quotes.findByIdAndCompanyId(link.getQuoteId(), p.getCompanyId()).orElse(null);
            if (cotizacion == null) continue;
            BigDecimal amt = costoDeCargos(cotizacion);
            if (approvedQuoteStatus(cotizacion.getStatus())) approvedCharges = approvedCharges.add(amt);
            else tentativeCharges = tentativeCharges.add(amt);
        }
        // Ejecutado = lo REALMENTE gastado: los cargos del proyecto —que
        // incluyen el material ya consumido a costo promedio— más los cargos de
        // las cotizaciones aprobadas. Lo planificado va al margen proyectado.
        List<ProjectCost> cargos = costs.findByProjectIdOrderByCostDateDesc(p.getId());
        BigDecimal executed = total(cargos).add(approvedCharges);
        // Comprometido: órdenes del proyecto que todavía no tienen factura.
        // No se suma al ejecutado —una OC puede cancelarse— pero descontarlo del
        // margen proyectado es lo que permite ver venir un sobrecosto.
        List<Long> invoicedPOs = purchaseInvoices
                .findByCompanyIdAndProjectId(p.getCompanyId(), p.getId())
                .stream().map(i -> i.getPurchaseOrder() != null ? i.getPurchaseOrder().getId() : null)
                .filter(java.util.Objects::nonNull).toList();
        BigDecimal committed = purchaseOrders
                .findByCompanyIdAndProjectId(p.getCompanyId(), p.getId())
                .stream()
                .filter(po -> !"cancelled".equalsIgnoreCase(String.valueOf(po.getStatus())))
                .filter(po -> !invoicedPOs.contains(po.getId()))
                .map(po -> po.getTotal() != null ? po.getTotal() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // Facturado y cobrado son distintos: se factura a crédito sin cobrar, y
        // se cobra un anticipo sin haber facturado.
        BigDecimal invoiced = totalInvoiced(p);

        List<Payment> paid = payments
                .findByCompanyIdAndProjectIdOrderByPaymentDateDesc(p.getCompanyId(), p.getId());
        BigDecimal collected = paid.stream().map(Payment::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);

        BigDecimal contracted = contracted(p, q -> quoteCharges.getSummary(q.getId()).total());
        BigDecimal margin = contracted.subtract(executed);
        // Proyectado: lo que quedaría si todo lo planificado se ejecuta y las
        // propuestas vivas se aprueban. Es el número que deja ver venir un
        // sobrecosto antes de que ocurra.
        BigDecimal projected = margin
                .subtract(pendingMaterial)
                .subtract(tentativeCharges)
                .subtract(committed);
        BigDecimal marginPct = contracted.signum() == 0 ? BigDecimal.ZERO
                : margin.multiply(new BigDecimal("100")).divide(contracted, 2, RoundingMode.HALF_UP);
        BigDecimal projectedMarginPct = contracted.signum() == 0 ? BigDecimal.ZERO
                : projected.multiply(new BigDecimal("100")).divide(contracted, 2, RoundingMode.HALF_UP);

        String clientName = clients.findByIdAndCompanyId(p.getClientId(), p.getCompanyId())
                .map(Client::getName).orElse(null);
        String quoteNumber = p.getQuoteId() == null ? null
                : quotes.findByIdAndCompanyId(p.getQuoteId(), p.getCompanyId())
                    .map(Quote::getDocNumber).orElse(null);

        // Cotizaciones asociadas al proyecto, para la vista de agregación.
        List<com.erp_maya.project.domain.ProjectQuote> quoteLinks =
                projectQuotes.findByCompanyIdAndProjectId(p.getCompanyId(), p.getId());
        int quoteCount = quoteLinks.size();
        List<ProjectDtos.QuoteRef> quoteRefs = withCosts
                ? quoteLinks.stream()
                    .map(link -> {
                        Quote q = quotes.findByIdAndCompanyId(link.getQuoteId(), p.getCompanyId()).orElse(null);
                        // Materiales de esta cotización (derivado).
                        BigDecimal qMaterials = materialRows.stream()
                                .filter(m -> link.getQuoteId().equals(m.getQuoteId()))
                                .map(this::plannedMaterialAmount)
                                .reduce(BigDecimal.ZERO, BigDecimal::add);
                        // Cargos manuales de esta cotización. Salen del resumen y no
                        // del repositorio: desde que la categoría es un id, el nombre
                        // legible lo resuelve QuoteChargeService, y de paso se ahorra
                        // una consulta que repetía lo que getSummary ya trae.
                        QuoteChargeDtos.Summary pricing = quoteCharges.getSummary(link.getQuoteId());
                        List<ProjectDtos.QuoteChargeRef> qCharges = pricing.charges().stream()
                                .map(c -> new ProjectDtos.QuoteChargeRef(c.category(), c.description(),
                                        c.calcType(), money(QuoteChargeService.sinIva(c.computedAmount(), q))))
                                .toList();
                        BigDecimal chargesSum = qCharges.stream()
                                .map(ProjectDtos.QuoteChargeRef::computedAmount)
                                .reduce(BigDecimal.ZERO, BigDecimal::add);
                        return new ProjectDtos.QuoteRef(
                                link.getQuoteId(),
                                q != null ? q.getDocNumber() : ("COT-" + link.getQuoteId()),
                                q != null ? q.getStatus() : "desconocido",
                                money(QuoteChargeService.sinIva(pricing.operatingCost(), q)), money(QuoteChargeService.sinIva(pricing.profitAmount(), q)),
                                // Con el IVA dentro de los precios, el de antes del ajuste ya lo lleva.
                                money(pricing.pricesIncludeTax() ? pricing.adjustedBase() : pricing.taxableSubtotal()),
                                money(pricing.taxRate()), money(pricing.tax()), money(pricing.total()),
                                link.getIncluded(), money(qMaterials), qCharges, money(QuoteChargeService.sinIva(pricing.operatingCost(), q)));
                    })
                    .toList()
                : List.of();

        return new ProjectDtos.Response(p.getId(), p.getCode(), p.getName(),
                p.getQuoteId(), quoteNumber, p.getClientId(), clientName,
                p.getCostCenterId(), p.getCurrency(), p.getStatus(),
                p.getStartDate(), p.getEndDate(), p.getNotes(),
                contracted, executed, committed, invoiced, collected, margin, projected, marginPct,
                projectedMarginPct,
                contracted.subtract(invoiced),
                contracted.subtract(collected),
                // Nunca negativo: facturar de más no es "costo sin facturar",
                // es margen, y ya se ve en `margin`.
                executed.subtract(invoiced).max(BigDecimal.ZERO),
                p.getCloseNote(),
                // Los mismos que suman el ejecutado: las gráficas del detalle dicen
                // con ellos en qué se fue el gasto y cuándo.
                withCosts ? costResponses(cargos) : List.of(),
                withCosts ? paid.stream().map(x -> new ProjectDtos.PaymentResponse(
                        x.getId(), x.getAmount(), x.getPaymentDate(),
                        x.getMethod(), x.getReference(),
                        x.getReceiptNumber(), x.getReceiptPrintedAt(), x.getQuoteId())).toList() : List.of(),
                money(materialsCost),
                money(materialsCostApproved),
                money(materialsCostTentative),
                quoteRefs,
                quoteCount);
    }

    private List<ProjectDtos.CostResponse> costResponses(List<ProjectCost> cargos) {
        Map<Long, StockMovement> salidas = salidasDe(cargos);
        return cargos.stream().map(c -> {
            StockMovement salida = c.getQuantity() == null ? null : salidas.get(c.getRefId());
            return new ProjectDtos.CostResponse(c.getId(), c.getSource(), c.getRefId(), c.getDescription(),
                    c.getAmount(), c.getCostDate(), c.getQuantity(),
                    salida == null ? null : salida.getQuantity().negate().subtract(c.getQuantity()),
                    salida == null ? null : salida.getProduct().getUnit(),
                    salida == null ? null : salida.getBranch().getName(), c.getPaidWith());
        }).toList();
    }

    private BigDecimal money(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    /** Estados de cotización que cuentan como firmes para el costo de materiales. */
    private static boolean approvedQuoteStatus(String status) {
        if (status == null) return false;
        String s = status.trim().toLowerCase();
        return s.equals("aprobada") || s.equals("convertida");
    }

    /** Lo planificado que aún no sale de bodega: (planificado − consumido) × costo. */
    private BigDecimal pendingMaterialAmount(ProjectMaterial material) {
        BigDecimal planned = material.getQuantityPlanned() == null
                ? BigDecimal.ZERO : material.getQuantityPlanned();
        BigDecimal consumed = material.getQuantityConsumed() == null
                ? BigDecimal.ZERO : material.getQuantityConsumed();
        BigDecimal pending = planned.subtract(consumed).max(BigDecimal.ZERO);
        BigDecimal unitCost = material.getUnitCostSnapshot() == null
                ? BigDecimal.ZERO : material.getUnitCostSnapshot();
        return unitCost.multiply(pending).setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal plannedMaterialAmount(ProjectMaterial material) {
        BigDecimal unitCost = material.getUnitCostSnapshot() == null
                ? BigDecimal.ZERO : material.getUnitCostSnapshot();
        BigDecimal quantity = material.getQuantityPlanned() == null
                ? BigDecimal.ZERO : material.getQuantityPlanned();
        return unitCost.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
    }
}
