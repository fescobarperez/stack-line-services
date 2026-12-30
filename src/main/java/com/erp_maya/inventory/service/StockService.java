package com.erp_maya.inventory.service;

import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.inventory.domain.ProductStock;
import com.erp_maya.inventory.domain.ProductStockLevel;
import com.erp_maya.inventory.domain.StockLocation;
import com.erp_maya.inventory.domain.StockLot;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.repository.ProductStockLevelRepository;
import com.erp_maya.inventory.repository.ProductStockRepository;
import com.erp_maya.inventory.repository.StockLocationRepository;
import com.erp_maya.inventory.repository.StockLotRepository;
import com.erp_maya.inventory.repository.StockMovementRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Existencias y kardex. {@link #move} es el punto único que mueve stock; la única
 * excepción es {@link OpeningStock}, la existencia inicial de una carga del catálogo.
 *
 * Ubicaciones: el saldo vive por (producto, sucursal, ubicación, lote). La
 * ubicación nula es la bodega de la sucursal: ahí sigue operando todo lo que
 * no la indica (POS, compras, traslados, proyectos). Un consultorio es una
 * ubicación con existencias propias; se reabastece con {@link #relocate}.
 *
 * Lotes: solo cambian de comportamiento los productos con control de lotes
 * (`products.lot_control` distinto de `none`). Para ellos:
 *  - toda entrada pide el lote (y su vencimiento si es `lot_expiry`);
 *  - una salida sin lote indicado sale del que vence primero (FEFO), y puede
 *    repartirse en varios lotes: un movimiento por lote;
 *  - ningún lote queda en negativo, y los vencidos, en cuarentena o
 *    retirados no se toman solos;
 *  - lo que había antes de activar los lotes queda como «sin lote» y es lo
 *    primero que sale: es lo más viejo.
 * Un producto sin control de lotes se comporta exactamente como antes.
 */
@Singleton
public class StockService {

    /** Política ante un lote vencido elegido a mano: `block` (por defecto) o `allow`. */
    public static final String EXPIRED_POLICY_KEY = "inventory.expired_policy";
    public static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");
    private static final Set<String> CONTROLES = Set.of("none", "lot", "lot_expiry");
    private static final Set<String> ESTADOS = Set.of(StockLot.ACTIVO, StockLot.CUARENTENA, StockLot.RETIRADO);
    private static final Set<String> TIPOS_UBICACION = Set.of("consultorio", "bodega", "otro");
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final int MAX_CODIGO = 40;
    /** El motivo de un ajuste que no es una diferencia sino la existencia con la que arranca el producto. */
    static final String EXISTENCIA_INICIAL = "inicial";
    /** El origen, en contabilidad, de las partidas de ajustes y bajas: el id es el del primer movimiento. */
    private static final String PARTIDA_AJUSTE = "stock_adjustment";

    /**
     * Lote pedido para un movimiento: uno existente (`lotId`) o un código, con
     * su vencimiento y el proveedor para las entradas. Todo puede ir nulo.
     */
    public record LotRef(@Nullable Long lotId, @Nullable String code, @Nullable LocalDate expiry,
                         @Nullable Long supplierId) {
        public LotRef(@Nullable Long lotId, @Nullable String code, @Nullable LocalDate expiry) {
            this(lotId, code, expiry, null);
        }

        public static LotRef ofCode(@Nullable String code) {
            return code == null || code.isBlank() ? null : new LotRef(null, code, null);
        }

        boolean vacio() {
            return lotId == null && (code == null || code.isBlank());
        }
    }

    /**
     * De dónde salió lo que ahora regresa: la sucursal y las referencias de la
     * salida, y las de devoluciones anteriores que ya regresaron una parte.
     * Siempre de la bodega de la sucursal (POS, traslados).
     */
    public record Origin(Branch branch, String refType, Collection<String> refIds,
                         @Nullable String returnedRefType, Collection<String> returnedRefIds) {
        public Origin(Branch branch, String refType, Collection<String> refIds) {
            this(branch, refType, refIds, null, List.of());
        }
    }

    private final ProductStockRepository stock;
    private final StockMovementRepository movements;
    private final StockLotRepository lots;
    private final StockLocationRepository locations;
    private final ProductStockLevelRepository levels;
    private final ProductRepository products;
    private final BranchRepository branches;
    private final UserRepository users;
    private final CompanySettingRepository settings;
    private final InventoryPostingService accounting;
    private final TenantContext tenant;

    public StockService(ProductStockRepository stock, StockMovementRepository movements, StockLotRepository lots,
                        StockLocationRepository locations, ProductStockLevelRepository levels,
                        ProductRepository products, BranchRepository branches, UserRepository users,
                        CompanySettingRepository settings, InventoryPostingService accounting, TenantContext tenant) {
        this.stock = stock;
        this.movements = movements;
        this.lots = lots;
        this.locations = locations;
        this.levels = levels;
        this.products = products;
        this.branches = branches;
        this.users = users;
        this.settings = settings;
        this.accounting = accounting;
        this.tenant = tenant;
    }

    // ── Consultas ────────────────────────────────────────────────────────

    /** Cuánto hay de cada uno en total; el que no tiene existencias no viene. */
    @Transactional
    public Map<Long, BigDecimal> totals(Collection<Long> productIds) {
        if (productIds.isEmpty()) return Map.of();
        return stock.totales(tenant.getCompanyId(), productIds).stream()
                .collect(Collectors.toMap(r -> (Long) r[0], r -> (BigDecimal) r[1]));
    }

    @Transactional
    public List<StockDtos.StockRow> listStock(Long branchId, Long productId) {
        Long companyId = tenant.getCompanyId();
        List<ProductStock> rows;
        if (branchId != null) {
            rows = stock.findByCompanyIdAndBranchId(companyId, branchId);
        } else if (productId != null) {
            rows = stock.findByCompanyIdAndProductId(companyId, productId);
        } else {
            rows = stock.findByCompanyId(companyId);
        }
        LocalDate hoy = hoy();
        return rows.stream().map(r -> toStockRow(r, hoy)).toList();
    }

    @Transactional
    public Page<StockDtos.Movement> listMovements(Long productId, LocalDate from, LocalDate to, Pageable pageable) {
        Long companyId = tenant.getCompanyId();
        if (from != null || to != null) {
            Instant desde = from == null ? Instant.EPOCH : from.atStartOfDay(GUATEMALA).toInstant();
            Instant hasta = to == null ? Instant.now() : to.plusDays(1).atStartOfDay(GUATEMALA).toInstant();
            Page<StockMovement> lapso = productId != null
                    ? movements.findByCompanyIdAndProductIdAndCreatedAtGreaterThanEqualsAndCreatedAtLessThanOrderByCreatedAtDescAndIdDesc(
                            companyId, productId, desde, hasta, pageable)
                    : movements.findByCompanyIdAndCreatedAtGreaterThanEqualsAndCreatedAtLessThanOrderByCreatedAtDescAndIdDesc(
                            companyId, desde, hasta, pageable);
            return lapso.map(StockService::toMovement);
        }
        Page<StockMovement> page = (productId != null)
                ? movements.findByCompanyIdAndProductIdOrderByCreatedAtDescAndIdDesc(companyId, productId, pageable)
                : movements.findByCompanyIdOrderByCreatedAtDescAndIdDesc(companyId, pageable);
        return page.map(StockService::toMovement);
    }

    /**
     * Saldos por lote con existencia, los que vencen primero arriba.
     *
     * @param days    solo los que vencen en esos días o menos (incluye vencidos)
     * @param expired true: solo vencidos
     */
    @Transactional
    public List<StockDtos.LotRow> listLots(@Nullable Long branchId, @Nullable Long productId,
                                          @Nullable Integer days, @Nullable Boolean expired, @Nullable String q) {
        LocalDate hoy = hoy();
        String filtro = q == null || q.isBlank() ? null : q.trim().toLowerCase();
        return stock.saldosPorLote(tenant.getCompanyId()).stream()
                .filter(ps -> ps.getQuantity().signum() > 0)
                .filter(ps -> branchId == null || branchId.equals(ps.getBranch().getId()))
                .filter(ps -> productId == null || productId.equals(ps.getProduct().getId()))
                .map(ps -> toLotRow(ps, hoy))
                .filter(r -> !Boolean.TRUE.equals(expired) || r.expired())
                .filter(r -> days == null || (r.daysLeft() != null && r.daysLeft() <= days))
                .filter(r -> filtro == null || contiene(r.code(), filtro) || contiene(r.productName(), filtro)
                        || contiene(r.sku(), filtro))
                .sorted(Comparator.comparing(StockDtos.LotRow::expiry, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(StockDtos.LotRow::productName, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(StockDtos.LotRow::branchName, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(StockDtos.LotRow::locationName, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    /**
     * Lotes por su código (sin distinguir mayúsculas), tengan o no existencia:
     * los exactos o, si no hay, los que lo contienen (hasta 10). Con lo que
     * queda de cada uno, sumando sus movimientos.
     */
    @Transactional
    public List<StockDtos.LotInfo> findLots(String code, @Nullable Long productId) {
        String c = code == null ? "" : code.trim();
        if (c.isEmpty()) throw new IllegalStateException("Indica el código del lote.");
        Long companyId = tenant.getCompanyId();
        List<StockLot> encontrados = lots.porCodigo(companyId, c);
        if (encontrados.isEmpty()) encontrados = lots.porCodigoParecido(companyId, c);
        LocalDate hoy = hoy();
        return encontrados.stream()
                .filter(l -> productId == null || productId.equals(l.getProduct().getId()))
                .limit(10)
                .map(l -> {
                    Product p = l.getProduct();
                    BigDecimal queda = movements.trazaDelLote(companyId, l.getId()).stream()
                            .map(StockMovement::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
                    return new StockDtos.LotInfo(l.getId(), p.getId(), p.getSku(), p.getName(), p.getUnit(), l.getCode(),
                            l.getExpiry(), l.getExpiry() == null ? null : dias(l.getExpiry(), hoy), l.getStatus(),
                            l.vencidoAl(hoy), queda);
                })
                .toList();
    }

    /** La traza del lote: cada entrada y salida, en qué sucursal y ubicación, por qué documento y quién. */
    @Transactional
    public List<StockDtos.Movement> lotMovements(Long lotId) {
        StockLot l = lote(lotId);
        return movements.trazaDelLote(tenant.getCompanyId(), l.getId()).stream()
                .map(StockService::toMovement).toList();
    }

    /** Cuánto de cada uno se puede vender en esa sucursal: lo mismo que ve la caja. El que no tiene no viene. */
    @Transactional
    public Map<Long, BigDecimal> sellable(Collection<Long> productIds, Long branchId) {
        if (productIds.isEmpty()) return Map.of();
        return stock.vendiblesPorSucursal(tenant.getCompanyId(), productIds, hoy()).stream()
                .filter(r -> branchId.equals(r[1]))
                .collect(Collectors.toMap(r -> (Long) r[0], r -> (BigDecimal) r[2]));
    }

    /** Lo que se puede sacar de la bodega de una sucursal (ver {@link #available(Product, Branch, String, StockLocation)}). */
    @Transactional
    public BigDecimal available(Product product, Branch branch, @Nullable String code) {
        return available(product, branch, code, null);
    }

    /**
     * Lo que se puede sacar de un producto en una sucursal y ubicación. Con
     * lote indicado, lo de ese lote; sin él, lo que tomaría el FEFO (sin
     * vencidos, cuarentena ni retirados). Sin control de lotes, la fila de ese
     * código, como antes.
     */
    @Transactional
    public BigDecimal available(Product product, Branch branch, @Nullable String code, @Nullable StockLocation location) {
        String codigo = code == null ? "" : code.trim();
        if (!product.usesLots() || !codigo.isEmpty()) {
            return fila(product, branch, location, codigo).map(ProductStock::getQuantity).orElse(BigDecimal.ZERO);
        }
        LocalDate hoy = hoy();
        return filasEn(product, branch, location).stream()
                .filter(ps -> usableSolo(ps, hoy))
                .map(ProductStock::getQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Lo que saldría de un lote si se sacara ahora (ver {@link #fefoPlan}). */
    public record LotTake(@Nullable Long lotId, @Nullable String code, @Nullable LocalDate expiry, BigDecimal quantity) {}

    /**
     * De qué lotes saldría `qty` de un producto en una sucursal y ubicación,
     * con el mismo orden FEFO que una salida real, sin mover nada. Si no
     * alcanza, reparte lo que hay: quien pregunta compara con lo pedido.
     * Sin control de lotes, una sola toma sin lote.
     */
    @Transactional
    public List<LotTake> fefoPlan(Product product, Branch branch, @Nullable StockLocation location, BigDecimal qty) {
        if (!product.usesLots()) {
            return List.of(new LotTake(null, null, null, qty.min(available(product, branch, null, location)).max(BigDecimal.ZERO)));
        }
        LocalDate hoy = hoy();
        List<LotTake> plan = new ArrayList<>();
        BigDecimal falta = qty;
        for (ProductStock ps : filasEn(product, branch, location).stream()
                .filter(x -> usableSolo(x, hoy)).sorted(ORDEN_FEFO).toList()) {
            if (falta.signum() <= 0) break;
            BigDecimal toma = ps.getQuantity().min(falta);
            StockLot l = ps.getLot();
            plan.add(new LotTake(l == null ? null : l.getId(), l == null ? ps.getBatch() : l.getCode(),
                    l == null ? null : l.getExpiry(), toma));
            falta = falta.subtract(toma);
        }
        return plan;
    }

    // ── Operaciones de pantalla ──────────────────────────────────────────

    @Transactional
    public StockDtos.Movement adjust(StockDtos.AdjustmentRequest req, @Nullable Long userId) {
        lock(List.of(req.productId()));
        Product product = products.findByIdAndCompanyId(req.productId(), tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + req.productId() + " no encontrado"));
        Branch branch = sucursal(req.branchId());
        StockLocation location = ubicacionDe(branch, req.locationId());
        // Un ajuste es una acción deliberada del usuario sobre una existencia:
        // si el producto no lleva, es un error que hay que decir, no ignorar.
        if (!tracksStock(product)) {
            throw new IllegalStateException(
                    product.getName() + " no lleva existencias: no se le puede ajustar inventario");
        }
        if (req.quantity().signum() == 0) {
            throw new IllegalStateException("La cantidad del ajuste no puede ser cero");
        }
        // La nota va en la referencia, como antes; ref_id admite 40 caracteres.
        String ref = req.note() == null || req.note().isBlank() ? null
                : req.note().length() > 40 ? req.note().substring(0, 40) : req.note();
        boolean inicial = EXISTENCIA_INICIAL.equalsIgnoreCase(req.reason());
        if (inicial && req.quantity().signum() < 0) {
            throw new IllegalStateException("La existencia inicial es una entrada: la cantidad debe ser mayor que cero");
        }
        // Con la bodega vacía se empieza de cero, al costo de la ficha: así se corrige uno mal escrito.
        BigDecimal costo = inicial && product.getCost() != null && product.getCost().signum() > 0
                && enBodega(product).signum() == 0 ? product.getCost() : null;
        List<StockMovement> hechos = move(product, branch, usuario(userId), "adjustment", req.quantity(),
                "adjustment", ref, new LotRef(req.lotId(), req.batch(), req.expiry()), location, costo);
        String detalle = product.getName() + (ref == null ? "" : " · " + ref);
        if (inicial) {
            accounting.opening(PARTIDA_AJUSTE, hechos.get(0).getId(), "Existencia inicial de " + detalle, ref, hechos);
        } else {
            accounting.difference(PARTIDA_AJUSTE, hechos.get(0).getId(), "Ajuste de inventario de " + detalle, ref, hechos);
        }
        // Una salida sin lote puede repartirse en varios; se devuelve el primero.
        return toMovement(hechos.get(0));
    }

    /**
     * Baja de un lote en una sucursal y ubicación (por vencimiento o daño):
     * sale del kárdex como `expiry_writeoff`. Se permite aunque el lote esté
     * vencido, en cuarentena o retirado: es justo para eso.
     */
    @Transactional
    public StockDtos.Movement writeOff(Long lotId, StockDtos.WriteOffRequest req, @Nullable Long userId) {
        StockLot l = lote(lotId);
        Branch branch = sucursal(req.branchId());
        StockLocation location = ubicacionDe(branch, req.locationId());
        Product product = l.getProduct();
        lock(product);
        BigDecimal hay = fila(product, branch, location, l.getCode()).map(ProductStock::getQuantity).orElse(BigDecimal.ZERO);
        BigDecimal cantidad = req.quantity() != null ? req.quantity() : hay;
        String donde = lugar(branch, location);
        if (cantidad.signum() <= 0) {
            throw new IllegalStateException("El lote " + l.getCode() + " no tiene existencias en " + donde + " para dar de baja");
        }
        if (cantidad.compareTo(hay) > 0) {
            throw new IllegalStateException("Del lote " + l.getCode() + " hay " + plano(hay) + " en " + donde
                    + "; no se pueden dar de baja " + plano(cantidad));
        }
        String ref = req.note() == null || req.note().isBlank() ? l.getCode()
                : req.note().length() > 40 ? req.note().substring(0, 40) : req.note();
        StockMovement m = post(product, branch, usuario(userId), "expiry_writeoff", cantidad.negate(),
                "lot_writeoff", ref, l, l.getCode(), location, AverageCost.of(product));
        accounting.difference(PARTIDA_AJUSTE, m.getId(), "Baja del lote " + l.getCode() + " de " + product.getName(),
                l.getCode(), List.of(m));
        return toMovement(m);
    }

    /** Pone un lote activo, en cuarentena o retirado. Los dos últimos no salen solos. */
    @Transactional
    public StockDtos.LotRow setLotStatus(Long lotId, StockDtos.LotStatusRequest req) {
        StockLot l = lote(lotId);
        String estado = req.status().trim().toLowerCase();
        if (!ESTADOS.contains(estado)) {
            throw new IllegalStateException("Estado de lote no válido: " + req.status()
                    + ". Usa activo, cuarentena o retirado.");
        }
        l.setStatus(estado);
        if (req.note() != null && !req.note().isBlank()) l.setNotes(req.note().trim());
        lots.update(l);
        LocalDate hoy = hoy();
        return stock.filasDelLote(tenant.getCompanyId(), l.getId()).stream()
                .findFirst().map(ps -> toLotRow(ps, hoy))
                .orElseGet(() -> new StockDtos.LotRow(l.getId(), l.getProduct().getId(), l.getProduct().getSku(),
                        l.getProduct().getName(), l.getProduct().getUnit(), l.getCode(), l.getExpiry(),
                        dias(l.getExpiry(), hoy), l.getStatus(), l.vencidoAl(hoy), null, null, BigDecimal.ZERO,
                        null, null));
    }

    /**
     * Movimiento interno dentro de una sucursal: de la bodega a un consultorio
     * (reabastecer) o entre dos ubicaciones. Sale como cualquier salida (FEFO
     * o el lote indicado) y entra con los mismos lotes. Las dos patas llevan la
     * misma referencia para leerlas juntas en el kárdex.
     */
    @Transactional
    public List<StockDtos.Movement> relocate(StockDtos.RelocationRequest req, @Nullable Long userId) {
        lock(List.of(req.productId()));
        Product product = products.findByIdAndCompanyId(req.productId(), tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + req.productId() + " no encontrado"));
        if (!tracksStock(product)) {
            throw new IllegalStateException(product.getName() + " no lleva existencias: no hay qué mover");
        }
        Branch branch = sucursal(req.branchId());
        StockLocation desde = ubicacionDe(branch, req.fromLocationId());
        StockLocation hacia = ubicacionDe(branch, req.toLocationId());
        if (Objects.equals(desde == null ? null : desde.getId(), hacia == null ? null : hacia.getId())) {
            throw new IllegalStateException("El origen y el destino son la misma ubicación.");
        }
        if (hacia != null && !hacia.isActive()) {
            throw new IllegalStateException(hacia.getName() + " está desactivado: no puede recibir existencias.");
        }
        BigDecimal cantidad = req.quantity();
        if (cantidad == null || cantidad.signum() <= 0) {
            throw new IllegalStateException("La cantidad debe ser mayor a cero");
        }
        // Sin lotes no hay validación en move(): aquí sí, para no dejar la bodega en negativo.
        if (!product.usesLots()) {
            BigDecimal hay = available(product, branch, null, desde);
            if (hay.compareTo(cantidad) < 0) {
                throw new IllegalStateException("En " + lugar(branch, desde) + " hay " + plano(hay) + " de "
                        + product.getName() + " y se quieren mover " + plano(cantidad) + ".");
            }
        }
        User user = usuario(userId);
        String ref = "REAB-" + Instant.now().toEpochMilli();
        LotRef lote = req.lotId() == null ? null : new LotRef(req.lotId(), null, null);
        List<StockMovement> salidas = move(product, branch, user, "relocation", cantidad.negate(), "relocation", ref,
                lote, desde);
        List<StockMovement> hechos = new ArrayList<>(salidas);
        for (StockMovement s : salidas) {
            StockLot l = s.getLot();
            hechos.add(post(product, branch, user, "relocation", s.getQuantity().negate(), "relocation", ref,
                    l, l != null ? l.getCode() : "", hacia, s.getUnitCost()));
        }
        return hechos.stream().map(StockService::toMovement).toList();
    }

    // ── Ubicaciones ──────────────────────────────────────────────────────

    @Transactional
    public List<StockDtos.LocationRow> listLocations() {
        return locations.todas(tenant.getCompanyId()).stream().map(StockService::toLocationRow).toList();
    }

    @Transactional
    public StockDtos.LocationRow createLocation(StockDtos.LocationRequest req) {
        Long companyId = tenant.getCompanyId();
        Branch branch = sucursal(req.branchId());
        String nombre = req.name().trim();
        if (locations.existsByCompanyIdAndBranchIdAndName(companyId, branch.getId(), nombre)) {
            throw new IllegalStateException("Ya existe «" + nombre + "» en " + branch.getName() + ".");
        }
        StockLocation l = new StockLocation();
        l.setCompanyId(companyId);
        l.setBranch(branch);
        l.setName(nombre);
        l.setKind(tipoUbicacion(req.kind()));
        l.setSaludResourceId(req.saludResourceId());
        l.setActive(req.active() == null || req.active());
        return toLocationRow(locations.save(l));
    }

    /** Cambia nombre, tipo, consultorio de Salud o estado. La sucursal no cambia: las existencias están ahí. */
    @Transactional
    public StockDtos.LocationRow updateLocation(Long id, StockDtos.LocationRequest req) {
        Long companyId = tenant.getCompanyId();
        StockLocation l = locations.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Ubicación " + id + " no encontrada"));
        if (!Objects.equals(l.getBranch().getId(), req.branchId())) {
            throw new IllegalStateException("Una ubicación no cambia de sucursal: crea una nueva en la otra sucursal.");
        }
        String nombre = req.name().trim();
        if (!nombre.equals(l.getName()) && locations.existsByCompanyIdAndBranchIdAndName(companyId, l.getBranch().getId(), nombre)) {
            throw new IllegalStateException("Ya existe «" + nombre + "» en " + l.getBranch().getName() + ".");
        }
        boolean activa = req.active() == null || req.active();
        if (!activa && l.isActive() && stock.conExistencias(companyId, l.getId())) {
            throw new IllegalStateException(l.getName() + " tiene existencias: devuélvelas a la bodega antes de desactivarlo.");
        }
        l.setName(nombre);
        l.setKind(tipoUbicacion(req.kind()));
        l.setSaludResourceId(req.saludResourceId());
        l.setActive(activa);
        return toLocationRow(locations.update(l));
    }

    // ── Mínimos ──────────────────────────────────────────────────────────

    /** Mínimo y reorden del producto en cada sucursal y ubicación donde se definieron, con lo disponible. */
    @Transactional
    public List<StockDtos.LevelRow> listLevels(Long productId) {
        Long companyId = tenant.getCompanyId();
        Product product = products.findByIdAndCompanyId(productId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + productId + " no encontrado"));
        Map<Long, String> sucursales = new LinkedHashMap<>();
        branches.findByCompanyId(companyId).forEach(b -> sucursales.put(b.getId(), b.getName()));
        Map<Long, String> ubicaciones = new LinkedHashMap<>();
        locations.todas(companyId).forEach(l -> ubicaciones.put(l.getId(), l.getName()));
        LocalDate hoy = hoy();
        List<ProductStock> filas = stock.findByCompanyIdAndProductId(companyId, productId);
        return levels.findByCompanyIdAndProductId(companyId, productId).stream()
                .map(n -> new StockDtos.LevelRow(n.getBranchId(), sucursales.get(n.getBranchId()),
                        n.getLocationId(), n.getLocationId() == null ? null : ubicaciones.get(n.getLocationId()),
                        n.getMinQty(), n.getReorderQty(), disponibleEn(filas, product, n.getBranchId(), n.getLocationId(), hoy)))
                .sorted(Comparator.comparing(StockDtos.LevelRow::branchName, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(StockDtos.LevelRow::locationName, Comparator.nullsFirst(Comparator.naturalOrder())))
                .toList();
    }

    /** Reemplaza todos los mínimos del producto. Una lista vacía los quita y vuelve al mínimo general. */
    @Transactional
    public List<StockDtos.LevelRow> saveLevels(Long productId, StockDtos.LevelsRequest req) {
        Long companyId = tenant.getCompanyId();
        Product product = products.findByIdAndCompanyId(productId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + productId + " no encontrado"));
        if (!tracksStock(product)) {
            throw new IllegalStateException(product.getName() + " no lleva existencias: no tiene mínimos");
        }
        Set<String> vistos = new HashSet<>();
        List<ProductStockLevel> nuevos = new ArrayList<>();
        for (StockDtos.LevelInput in : req.levels()) {
            Branch branch = sucursal(in.branchId());
            StockLocation location = ubicacionDe(branch, in.locationId());
            if (!vistos.add(branch.getId() + ":" + (location == null ? 0 : location.getId()))) {
                throw new IllegalStateException("Hay dos mínimos para " + lugar(branch, location) + ": deja uno.");
            }
            if (in.minQty().signum() < 0 || (in.reorderQty() != null && in.reorderQty().compareTo(in.minQty()) < 0)) {
                throw new IllegalStateException("En " + lugar(branch, location)
                        + " el mínimo no puede ser negativo y el punto de reorden no puede quedar debajo del mínimo.");
            }
            ProductStockLevel n = new ProductStockLevel();
            n.setCompanyId(companyId);
            n.setProductId(product.getId());
            n.setBranchId(branch.getId());
            n.setLocationId(location == null ? null : location.getId());
            n.setMinQty(in.minQty());
            n.setReorderQty(in.reorderQty());
            nuevos.add(n);
        }
        levels.deleteAll(levels.findByCompanyIdAndProductId(companyId, product.getId()));
        levels.saveAll(nuevos);
        return listLevels(product.getId());
    }

    // ── El punto único que mueve existencias ─────────────────────────────

    /**
     * Aparta la existencia y el costo promedio de esos productos hasta que
     * termine la transacción. Sin esto, dos movimientos a la vez leen el mismo
     * saldo y el último en guardar borra lo que descontó el otro.
     *
     * Quien mueve varios productos, o mira cuánto hay antes de moverlo, lo llama
     * primero y con todos: lo que se lee después ya no cambia, y como siempre se
     * apartan en el mismo orden, dos operaciones no se quedan esperando entre sí.
     */
    @Transactional
    public void lock(Collection<Long> productIds) {
        List<Long> ids = productIds.stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (!ids.isEmpty()) products.lockFor(tenant.getCompanyId(), ids);
    }

    private void lock(Product product) {
        lock(List.of(product.getId()));
    }

    /**
     * ¿Este producto lleva existencias? Un servicio —mano de obra, un anticipo
     * facturado— no tiene kardex ni bodega. `tracks_stock` llegó en la 039 pero
     * nadie lo miraba: hasta ahora vender un servicio descontaba existencias de
     * algo que no existe.
     *
     * Nulo se trata como que SÍ lleva: la columna es NOT NULL DEFAULT TRUE, y
     * ante la duda es mejor mover el kardex de más que perder un movimiento.
     */
    public static boolean tracksStock(Product p) {
        return p != null && !Boolean.FALSE.equals(p.getTracksStock());
    }

    /**
     * Firma anterior, que siguen usando POS, compras, traslados y toma física:
     * en la bodega de la sucursal; `batch` es el código del lote o vacío.
     * Devuelve el primer movimiento (una salida con lotes puede repartirse en
     * varios) o null si el producto no lleva existencias.
     */
    @Transactional
    public StockMovement applyMovement(Product product, Branch branch, User user, String type,
                                       BigDecimal qty, String refType, String refId, String batch) {
        List<StockMovement> hechos = move(product, branch, user, type, qty, refType, refId, LotRef.ofCode(batch), null);
        return hechos.isEmpty() ? null : hechos.get(0);
    }

    /** {@link #move(Product, Branch, User, String, BigDecimal, String, String, LotRef, StockLocation)} en la bodega. */
    @Transactional
    public List<StockMovement> move(Product product, Branch branch, @Nullable User user, String type,
                                    BigDecimal qty, String refType, String refId, @Nullable LotRef lot) {
        return move(product, branch, user, type, qty, refType, refId, lot, null);
    }

    /**
     * Registra el movimiento en el kardex y actualiza la existencia de la
     * (producto, sucursal, ubicación, lote). qty con signo: negativo descuenta.
     *
     * Devuelve los movimientos hechos: vacío si el producto no lleva
     * existencias; varios si una salida se repartió entre lotes.
     */
    @Transactional
    public List<StockMovement> move(Product product, Branch branch, @Nullable User user, String type,
                                    BigDecimal qty, String refType, String refId, @Nullable LotRef lot,
                                    @Nullable StockLocation location) {
        return move(product, branch, user, type, qty, refType, refId, lot, location, null);
    }

    /**
     * Lo mismo, con un costo por unidad propio: el de una compra, o el que tenía
     * lo que ahora regresa. Ese costo cambia el promedio del producto; sin él, el
     * movimiento va al promedio de hoy y el promedio no cambia.
     *
     * Si todavía no hay promedio, lo que entra lo fija en el costo de la ficha: a
     * eso se contabiliza, y vacío lo pondría la primera compra, también a lo que ya había.
     */
    @Transactional
    public List<StockMovement> move(Product product, Branch branch, @Nullable User user, String type,
                                    BigDecimal qty, String refType, String refId, @Nullable LotRef lot,
                                    @Nullable StockLocation location, @Nullable BigDecimal costoPropio) {
        if (!tracksStock(product) || qty == null || qty.signum() == 0) {
            return List.of();
        }
        lock(product);
        BigDecimal costo = costoPropio != null ? costoPropio : AverageCost.of(product);
        if (costoPropio != null) promediar(product, qty, costoPropio);
        else if (qty.signum() > 0 && costo != null) product.setAvgCost(costo);
        if (!product.usesLots()) {
            // Como siempre: el lote, si viene, es solo una etiqueta de la fila.
            String codigo = lot != null && lot.code() != null ? lot.code().trim() : "";
            return List.of(post(product, branch, user, type, qty, refType, refId, null, codigo, location, costo));
        }
        if (qty.signum() > 0) {
            StockLot l = loteDeEntrada(product, lot);
            return List.of(post(product, branch, user, type, qty, refType, refId, l, l.getCode(), location, costo));
        }
        BigDecimal pedido = qty.negate();
        if (lot != null && !lot.vacio()) {
            StockLot l = loteExistente(product, lot);
            validarSalidaDeLote(product, branch, location, l, pedido);
            return List.of(post(product, branch, user, type, qty, refType, refId, l, l.getCode(), location, costo));
        }
        // FEFO: se arma el reparto completo antes de mover nada.
        LocalDate hoy = hoy();
        List<ProductStock> filas = filasEn(product, branch, location);
        List<ProductStock> usables = filas.stream()
                .filter(ps -> usableSolo(ps, hoy))
                .sorted(ORDEN_FEFO)
                .toList();
        BigDecimal disponible = usables.stream().map(ProductStock::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (disponible.compareTo(pedido) < 0) {
            BigDecimal noUsable = filas.stream()
                    .filter(ps -> ps.getQuantity().signum() > 0 && !usableSolo(ps, hoy))
                    .map(ProductStock::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            throw new IllegalStateException("Existencias insuficientes de " + product.getName() + " en "
                    + lugar(branch, location) + ": hay " + plano(disponible) + " disponibles y se piden " + plano(pedido)
                    + (noUsable.signum() > 0
                        ? ". Otras " + plano(noUsable) + " están en lotes vencidos, en cuarentena o retirados."
                        : "."));
        }
        List<StockMovement> hechos = new ArrayList<>();
        BigDecimal falta = pedido;
        for (ProductStock ps : usables) {
            if (falta.signum() <= 0) break;
            BigDecimal toma = ps.getQuantity().min(falta);
            StockLot l = ps.getLot();
            hechos.add(post(product, branch, user, type, toma.negate(), refType, refId, l,
                    l != null ? l.getCode() : ps.getBatch(), location, costo));
            falta = falta.subtract(toma);
        }
        return hechos;
    }

    /**
     * Deja el promedio como queda después de mover `qty` a ese costo. Se llama antes de mover.
     * Lo que ya había sin promedio cuenta al costo de la ficha, que es en lo que está valuado.
     */
    private void promediar(Product product, BigDecimal qty, BigDecimal costo) {
        product.setAvgCost(AverageCost.next(enBodega(product), AverageCost.of(product), qty, costo));
    }

    /** Lo que hay del producto en todas las sucursales. */
    private BigDecimal enBodega(Product product) {
        return stock.findByCompanyIdAndProductId(tenant.getCompanyId(), product.getId()).stream()
                .map(ProductStock::getQuantity).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /**
     * Devuelve existencias al lote del que salieron: anulación de venta, nota
     * de crédito o recepción de un traslado. Sin control de lotes, entra a la
     * fila sin lote como siempre. Siempre en la bodega de la sucursal.
     *
     * Se reparte según lo que salió de cada lote con las referencias de
     * `origin`, menos lo que ya regresó por devoluciones anteriores. Si se
     * devuelve más de lo que salió, falla: no hay de qué lote sacar el dato.
     *
     * Regresa al costo con que salió. Si el original es anterior a la 125 y no lo
     * tiene, el movimiento queda sin costo y no genera partida: la salida tampoco
     * la generó.
     */
    @Transactional
    public List<StockMovement> returnToOrigin(Product product, Branch branch, @Nullable User user, String type,
                                              BigDecimal qty, String refType, String refId, Origin origin) {
        if (!tracksStock(product) || qty == null || qty.signum() <= 0) {
            return List.of();
        }
        lock(product);
        Long companyId = tenant.getCompanyId();
        List<StockMovement> salidas = origin.refIds().isEmpty() ? List.of()
                : movements.porReferencia(companyId, product.getId(), origin.branch().getId(),
                        origin.refType(), origin.refIds());
        BigDecimal costo = costoDeSalida(salidas);
        if (costo != null) promediar(product, qty, costo);
        if (!product.usesLots()) {
            return List.of(post(product, branch, user, type, qty, refType, refId, null, "", null, costo));
        }
        // Lo que salió por lote (null = sin lote, existencia anterior a los lotes).
        Map<Long, BigDecimal> pendiente = new LinkedHashMap<>();
        Map<Long, StockLot> porId = new LinkedHashMap<>();
        for (StockMovement m : salidas) {
            if (m.getLocation() != null) continue;   // solo la bodega
            Long clave = m.getLot() != null ? m.getLot().getId() : null;
            if (m.getLot() != null) porId.put(clave, m.getLot());
            pendiente.merge(clave, m.getQuantity().negate(), BigDecimal::add);
        }
        if (origin.returnedRefType() != null && !origin.returnedRefIds().isEmpty()) {
            for (StockMovement m : movements.porReferencia(companyId, product.getId(), origin.branch().getId(),
                    origin.returnedRefType(), origin.returnedRefIds())) {
                if (m.getLocation() != null) continue;
                Long clave = m.getLot() != null ? m.getLot().getId() : null;
                pendiente.merge(clave, m.getQuantity().negate(), BigDecimal::add);
            }
        }
        BigDecimal posible = pendiente.values().stream().filter(v -> v.signum() > 0)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (posible.compareTo(qty) < 0) {
            String documento = switch (origin.refType()) {
                case "sale" -> "la venta ";
                case "transfer" -> "el traslado ";
                default -> "el documento ";
            } + String.join(", ", origin.refIds());
            throw new IllegalStateException(product.getName() + " maneja lotes y se quieren devolver " + plano(qty)
                    + ", pero de " + documento + " solo quedan " + plano(posible) + " por devolver. Sin ese dato no se "
                    + "sabe a qué lote regresa: regístralo como ajuste de entrada con su lote.");
        }
        List<StockMovement> hechos = new ArrayList<>();
        BigDecimal falta = qty;
        for (Map.Entry<Long, BigDecimal> e : pendiente.entrySet()) {
            if (falta.signum() <= 0) break;
            if (e.getValue().signum() <= 0) continue;
            BigDecimal toma = e.getValue().min(falta);
            StockLot l = e.getKey() == null ? null : porId.get(e.getKey());
            hechos.add(post(product, branch, user, type, toma, refType, refId, l, l == null ? "" : l.getCode(), null, costo));
            falta = falta.subtract(toma);
        }
        return hechos;
    }

    /** El costo por unidad de lo que salió; ponderado, por si salió en varias partes. Nulo si no quedó registrado. */
    static BigDecimal costoDeSalida(List<StockMovement> salidas) {
        BigDecimal unidades = BigDecimal.ZERO;
        BigDecimal valor = BigDecimal.ZERO;
        for (StockMovement m : salidas) {
            if (m.getUnitCost() == null || m.getQuantity().signum() >= 0) continue;
            unidades = unidades.add(m.getQuantity());
            valor = valor.add(m.getQuantity().multiply(m.getUnitCost()));
        }
        return unidades.signum() == 0 ? null : valor.divide(unidades, 6, java.math.RoundingMode.HALF_UP);
    }

    /**
     * Deshace todo lo que se movió con una referencia: cada movimiento, con el
     * signo contrario, al mismo costo y en su mismo lote y ubicación. Si lo que hay
     * que volver a sacar de un lote ya no está, falla y dice cuál.
     */
    @Transactional
    public List<StockMovement> undo(String refType, String refId, String type, @Nullable User user) {
        List<StockMovement> hechos = new ArrayList<>();
        List<StockMovement> originales = movements.deReferencia(tenant.getCompanyId(), refType, refId);
        lock(originales.stream().map(m -> m.getProduct().getId()).toList());
        for (StockMovement m : originales) {
            LotRef lote = m.getLot() == null ? null : new LotRef(m.getLot().getId(), null, null);
            List<StockMovement> vuelta = move(m.getProduct(), m.getBranch(), user, type, m.getQuantity().negate(),
                    refType, refId, lote, m.getLocation(), m.getUnitCost());
            // Lo que se movió sin costo, antes de la 125, se deshace igual: sin él.
            if (m.getUnitCost() == null) vuelta.forEach(v -> v.setUnitCost(null));
            hechos.addAll(vuelta);
        }
        return hechos;
    }

    /** Ciertos movimientos del kárdex, por su id. */
    @Transactional
    public Map<Long, StockMovement> movementsById(Collection<Long> ids) {
        Map<Long, StockMovement> out = new LinkedHashMap<>();
        if (!ids.isEmpty()) movements.porId(tenant.getCompanyId(), ids).forEach(m -> out.put(m.getId(), m));
        return out;
    }

    /**
     * Regresa una salida, toda o en parte, a donde estaba: su lote, su ubicación y
     * con su misma referencia. `costo` es el de cada unidad al salir y vuelve a
     * entrar al promedio.
     */
    @Transactional
    public StockMovement returnPart(StockMovement salida, BigDecimal qty, BigDecimal costo, String type,
                                    @Nullable User user) {
        Product product = salida.getProduct();
        if (!tracksStock(product)) {
            throw new IllegalStateException(product.getName() + " ya no controla existencias: no se puede devolver a bodega.");
        }
        lock(product);
        promediar(product, qty, costo);
        StockLot lote = salida.getLot();
        return post(product, salida.getBranch(), user, type, qty, salida.getRefType(), salida.getRefId(),
                lote, lote == null ? "" : lote.getCode(), salida.getLocation(), costo);
    }

    // ── Lotes ────────────────────────────────────────────────────────────

    /** Valida el cambio de control de lotes de un producto antes de guardarlo. */
    @Transactional
    public void checkLotControlChange(Product product, String nuevo) {
        if (!CONTROLES.contains(nuevo)) {
            throw new IllegalStateException("Control de lotes no válido: " + nuevo + ". Usa none, lot o lot_expiry.");
        }
        if (!"none".equals(nuevo) && Boolean.FALSE.equals(product.getTracksStock())) {
            throw new IllegalStateException(product.getName() + " no lleva existencias: no puede manejar lotes");
        }
        if ("none".equals(nuevo) && product.usesLots() && product.getId() != null) {
            boolean conLotes = stock.findByCompanyIdAndProductId(tenant.getCompanyId(), product.getId()).stream()
                    .anyMatch(ps -> ps.getLot() != null && ps.getQuantity().signum() != 0);
            if (conLotes) {
                throw new IllegalStateException(product.getName() + " tiene existencias en lotes: dalas de baja o "
                        + "véndelas antes de quitarle el control de lotes.");
            }
        }
    }

    private StockLot loteDeEntrada(Product product, @Nullable LotRef ref) {
        if (ref == null || ref.vacio()) {
            throw new IllegalStateException(product.getName() + " maneja lotes: indica el lote"
                    + (product.requiresExpiry() ? " y su vencimiento" : "") + " de lo que entra.");
        }
        Long companyId = tenant.getCompanyId();
        if (ref.lotId() != null) {
            StockLot l = loteExistente(product, ref);
            if (ref.expiry() != null && l.getExpiry() == null) {
                l.setExpiry(ref.expiry());
                lots.update(l);
            }
            return l;
        }
        String codigo = ref.code().trim();
        if (codigo.length() > MAX_CODIGO) {
            throw new IllegalStateException("El código de lote admite hasta " + MAX_CODIGO + " caracteres: " + codigo);
        }
        StockLot l = lots.findByCompanyIdAndProductIdAndCode(companyId, product.getId(), codigo).orElse(null);
        if (l != null) {
            if (ref.expiry() != null && l.getExpiry() != null && !ref.expiry().equals(l.getExpiry())) {
                throw new IllegalStateException("El lote " + codigo + " de " + product.getName() + " ya existe con vencimiento "
                        + l.getExpiry().format(DMY) + ", no " + ref.expiry().format(DMY) + ". Revisa el lote o la fecha.");
            }
            if (ref.expiry() != null && l.getExpiry() == null) {
                l.setExpiry(ref.expiry());
                lots.update(l);
            }
            if (product.requiresExpiry() && l.getExpiry() == null) {
                throw new IllegalStateException("El lote " + codigo + " de " + product.getName() + " no tiene vencimiento: indícalo.");
            }
            return l;
        }
        if (product.requiresExpiry() && ref.expiry() == null) {
            throw new IllegalStateException(product.getName() + " exige el vencimiento de cada lote: indícalo para el lote " + codigo + ".");
        }
        StockLot nuevo = new StockLot();
        nuevo.setCompanyId(companyId);
        nuevo.setProduct(product);
        nuevo.setCode(codigo);
        nuevo.setExpiry(ref.expiry());
        nuevo.setSupplierId(ref.supplierId());
        nuevo.setStatus(StockLot.ACTIVO);
        return lots.save(nuevo);
    }

    private StockLot loteExistente(Product product, LotRef ref) {
        Long companyId = tenant.getCompanyId();
        StockLot l = ref.lotId() != null
                ? lots.findByIdAndCompanyId(ref.lotId(), companyId).orElse(null)
                : lots.findByCompanyIdAndProductIdAndCode(companyId, product.getId(), ref.code().trim()).orElse(null);
        if (l == null) {
            String cual = ref.lotId() != null ? String.valueOf(ref.lotId()) : ref.code().trim();
            throw new IllegalStateException("No existe el lote " + cual + " de " + product.getName() + ".");
        }
        if (!Objects.equals(l.getProduct().getId(), product.getId())) {
            throw new IllegalStateException("El lote " + l.getCode() + " no es de " + product.getName() + ".");
        }
        return l;
    }

    /** Un lote elegido a mano: activo, no vencido (salvo que la empresa lo permita) y con existencia ahí. */
    private void validarSalidaDeLote(Product product, Branch branch, @Nullable StockLocation location,
                                     StockLot l, BigDecimal pedido) {
        if (!StockLot.ACTIVO.equals(l.getStatus())) {
            throw new IllegalStateException("El lote " + l.getCode() + " de " + product.getName() + " está "
                    + l.getStatus() + ": no se puede usar.");
        }
        if (l.vencidoAl(hoy()) && !"allow".equals(politicaVencidos())) {
            throw new IllegalStateException("El lote " + l.getCode() + " de " + product.getName() + " venció el "
                    + l.getExpiry().format(DMY) + ": no se puede usar. Dalo de baja en Inventario → Lotes.");
        }
        BigDecimal hay = fila(product, branch, location, l.getCode()).map(ProductStock::getQuantity).orElse(BigDecimal.ZERO);
        if (hay.compareTo(pedido) < 0) {
            throw new IllegalStateException("Del lote " + l.getCode() + " de " + product.getName() + " hay "
                    + plano(hay) + " en " + lugar(branch, location) + " y se piden " + plano(pedido) + ".");
        }
    }

    /** ¿El FEFO puede tomar de esta fila? Con existencia, y si tiene lote: activo y sin vencer. */
    static boolean usableSolo(ProductStock ps, LocalDate hoy) {
        if (ps.getQuantity().signum() <= 0) return false;
        StockLot l = ps.getLot();
        if (l == null) return true;
        return StockLot.ACTIVO.equals(l.getStatus()) && !l.vencidoAl(hoy);
    }

    /** Primero lo que había sin lote (lo más viejo); luego lo que vence antes; sin vencimiento al final. */
    private static final Comparator<ProductStock> ORDEN_FEFO = Comparator
            .comparing((ProductStock ps) -> ps.getLot() == null ? 0 : 1)
            .thenComparing(ps -> ps.getLot() == null ? null : ps.getLot().getExpiry(),
                    Comparator.nullsLast(Comparator.naturalOrder()))
            .thenComparing(ps -> ps.getLot() == null ? 0L : ps.getLot().getId());

    private String politicaVencidos() {
        return settings.findByCompanyIdAndSettingKey(tenant.getCompanyId(), EXPIRED_POLICY_KEY)
                .map(s -> s.getSettingValue() == null ? "block" : s.getSettingValue().trim().toLowerCase())
                .orElse("block");
    }

    // ── Escritura ────────────────────────────────────────────────────────

    /** Escribe el movimiento y el saldo de la fila (producto, sucursal, ubicación, código de lote). Sin validar. */
    private StockMovement post(Product product, Branch branch, @Nullable User user, String type, BigDecimal qty,
                               String refType, String refId, @Nullable StockLot lot, String batch,
                               @Nullable StockLocation location, @Nullable BigDecimal unitCost) {
        Long companyId = tenant.getCompanyId();

        StockMovement m = new StockMovement();
        m.setCompanyId(companyId);
        m.setProduct(product);
        m.setBranch(branch);
        m.setUser(user);
        m.setMovementType(type);
        m.setQuantity(qty);
        m.setUnitCost(unitCost);
        m.setRefType(refType);
        m.setRefId(refId);
        m.setLot(lot);
        m.setLocation(location);
        movements.save(m);

        ProductStock ps = fila(product, branch, location, batch).orElse(null);
        if (ps == null) {
            ps = new ProductStock();
            ps.setCompanyId(companyId);
            ps.setProduct(product);
            ps.setBranch(branch);
            ps.setLocation(location);
            ps.setBatch(batch);
            ps.setLot(lot);
            ps.setExpiry(lot != null ? lot.getExpiry() : null);
            ps.setQuantity(BigDecimal.ZERO);
            ps = stock.save(ps);
        } else if (lot != null && (ps.getLot() == null || !Objects.equals(ps.getExpiry(), lot.getExpiry()))) {
            ps.setLot(lot);
            ps.setExpiry(lot.getExpiry());
        }
        ps.setQuantity(ps.getQuantity().add(qty));
        stock.update(ps);
        return m;
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    /** La fila (producto, sucursal, ubicación, código) si existe. */
    private java.util.Optional<ProductStock> fila(Product product, Branch branch, @Nullable StockLocation location, String batch) {
        Long companyId = tenant.getCompanyId();
        return location == null
                ? stock.findByCompanyIdAndProductIdAndBranchIdAndLocationIsNullAndBatch(companyId, product.getId(), branch.getId(), batch)
                : stock.findByCompanyIdAndProductIdAndBranchIdAndLocationIdAndBatch(companyId, product.getId(), branch.getId(), location.getId(), batch);
    }

    /** Las filas del producto en esa sucursal y ubicación (nula = la bodega). */
    private List<ProductStock> filasEn(Product product, Branch branch, @Nullable StockLocation location) {
        Long id = location == null ? null : location.getId();
        return stock.filasDe(tenant.getCompanyId(), product.getId(), branch.getId()).stream()
                .filter(ps -> Objects.equals(ps.getLocation() == null ? null : ps.getLocation().getId(), id))
                .toList();
    }

    /** Lo disponible de un producto en una sucursal y ubicación, a partir de sus filas ya cargadas. */
    static BigDecimal disponibleEn(List<ProductStock> filas, Product product, Long branchId, @Nullable Long locationId,
                                   LocalDate hoy) {
        return filas.stream()
                .filter(ps -> Objects.equals(ps.getBranch().getId(), branchId))
                .filter(ps -> Objects.equals(ps.getLocation() == null ? null : ps.getLocation().getId(), locationId))
                .filter(ps -> usableSolo(ps, hoy))
                .map(ProductStock::getQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** La ubicación pedida, de esa sucursal; nula = la bodega. */
    private StockLocation ubicacionDe(Branch branch, @Nullable Long locationId) {
        if (locationId == null) return null;
        StockLocation l = locations.findByIdAndCompanyId(locationId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Ubicación " + locationId + " no encontrada"));
        if (!Objects.equals(l.getBranch().getId(), branch.getId())) {
            throw new IllegalStateException(l.getName() + " no es de " + branch.getName() + ".");
        }
        return l;
    }

    private static String tipoUbicacion(@Nullable String kind) {
        String k = kind == null || kind.isBlank() ? "consultorio" : kind.trim().toLowerCase();
        if (!TIPOS_UBICACION.contains(k)) {
            throw new IllegalStateException("Tipo de ubicación no válido: " + kind + ". Usa consultorio, bodega u otro.");
        }
        return k;
    }

    private StockLot lote(Long lotId) {
        return lots.findByIdAndCompanyId(lotId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Lote " + lotId + " no encontrado"));
    }

    private Branch sucursal(Long branchId) {
        return branches.findByIdAndCompanyId(branchId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Sucursal " + branchId + " no encontrada"));
    }

    private User usuario(@Nullable Long userId) {
        return userId == null ? null : users.findByIdAndCompanyId(userId, tenant.getCompanyId()).orElse(null);
    }

    /** «Bodega Central» o «Consultorio 2 (Bodega Central)». */
    public static String lugar(Branch branch, @Nullable StockLocation location) {
        return location == null ? branch.getName() : location.getName() + " (" + branch.getName() + ")";
    }

    static LocalDate hoy() {
        return LocalDate.now(GUATEMALA);
    }

    static Long dias(@Nullable LocalDate expiry, LocalDate hoy) {
        return expiry == null ? null : ChronoUnit.DAYS.between(hoy, expiry);
    }

    private static boolean contiene(String texto, String filtro) {
        return texto != null && texto.toLowerCase().contains(filtro);
    }

    static String plano(BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static StockDtos.StockRow toStockRow(ProductStock s, LocalDate hoy) {
        Product p = s.getProduct();
        Branch b = s.getBranch();
        StockLot l = s.getLot();
        StockLocation loc = s.getLocation();
        boolean vencido = l != null && l.vencidoAl(hoy);
        boolean usable = l == null || (StockLot.ACTIVO.equals(l.getStatus()) && !vencido);
        BigDecimal disponible = usable ? s.getQuantity() : BigDecimal.ZERO;
        return new StockDtos.StockRow(s.getId(),
                p != null ? p.getId() : null, p != null ? p.getSku() : null, p != null ? p.getName() : null,
                b != null ? b.getId() : null, b != null ? b.getName() : null,
                s.getQuantity(), s.getBatch(), l != null ? l.getExpiry() : s.getExpiry(),
                l != null ? l.getId() : null, l != null ? l.getStatus() : null, vencido, disponible,
                loc != null ? loc.getId() : null, loc != null ? loc.getName() : null);
    }

    private static StockDtos.LotRow toLotRow(ProductStock ps, LocalDate hoy) {
        StockLot l = ps.getLot();
        Product p = ps.getProduct();
        Branch b = ps.getBranch();
        StockLocation loc = ps.getLocation();
        return new StockDtos.LotRow(l.getId(), p.getId(), p.getSku(), p.getName(), p.getUnit(),
                l.getCode(), l.getExpiry(), dias(l.getExpiry(), hoy), l.getStatus(), l.vencidoAl(hoy),
                b != null ? b.getId() : null, b != null ? b.getName() : null, ps.getQuantity(),
                loc != null ? loc.getId() : null, loc != null ? loc.getName() : null);
    }

    private static StockDtos.Movement toMovement(StockMovement m) {
        Product p = m.getProduct();
        Branch b = m.getBranch();
        User u = m.getUser();
        StockLot l = m.getLot();
        StockLocation loc = m.getLocation();
        return new StockDtos.Movement(m.getId(),
                p != null ? p.getId() : null, p != null ? p.getSku() : null, p != null ? p.getName() : null,
                b != null ? b.getId() : null, b != null ? b.getName() : null,
                m.getMovementType(), m.getQuantity(), m.getRefType(), m.getRefId(),
                u != null ? u.getId() : null, m.getCreatedAt(),
                l != null ? l.getId() : null, l != null ? l.getCode() : null, l != null ? l.getExpiry() : null,
                u != null ? u.getName() : null,
                loc != null ? loc.getId() : null, loc != null ? loc.getName() : null);
    }

    private static StockDtos.LocationRow toLocationRow(StockLocation l) {
        Branch b = l.getBranch();
        return new StockDtos.LocationRow(l.getId(), b != null ? b.getId() : null, b != null ? b.getName() : null,
                l.getName(), l.getKind(), l.getSaludResourceId(), l.isActive());
    }
}
