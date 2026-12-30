package com.erp_maya.salud.service;

import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.catalog.repository.ProductRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.inventory.domain.StockLocation;
import com.erp_maya.inventory.domain.StockLot;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.repository.StockLocationRepository;
import com.erp_maya.inventory.repository.StockLotRepository;
import com.erp_maya.inventory.repository.StockMovementRepository;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.salud.domain.Appointment;
import com.erp_maya.salud.domain.AccessLog;
import com.erp_maya.salud.domain.AppointmentSupply;
import com.erp_maya.salud.domain.PatientVaccine;
import com.erp_maya.salud.domain.TypeSupply;
import com.erp_maya.salud.dto.SuppliesDtos;
import com.erp_maya.salud.domain.AppointmentRow;
import com.erp_maya.salud.repository.AccessLogRepository;
import com.erp_maya.salud.repository.AppointmentRepository;
import com.erp_maya.salud.repository.AppointmentRowRepository;
import com.erp_maya.salud.repository.AppointmentSupplyRepository;
import com.erp_maya.salud.repository.AppointmentTypeRepository;
import com.erp_maya.salud.repository.ChargeRepository;
import com.erp_maya.salud.repository.PatientRowRepository;
import com.erp_maya.salud.repository.PatientVaccineRepository;
import com.erp_maya.salud.repository.ResourceRepository;
import com.erp_maya.salud.repository.TypeSupplyRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import static com.erp_maya.salud.service.SaludAccess.AGENDA_CONFIG;
import static com.erp_maya.salud.service.SaludAccess.BILLING;
import static com.erp_maya.salud.service.SaludAccess.CLINICAL;
import static com.erp_maya.salud.service.SaludAccess.CREAR;
import static com.erp_maya.salud.service.SaludAccess.EDITAR;
import static com.erp_maya.salud.service.SaludAccess.SUPPLIES;
import static com.erp_maya.salud.service.SaludAccess.VER;

/**
 * Insumos usados en una cita (fase 2a de insumos clínicos).
 *
 * La lista vive en la cita, no en el expediente: la recepción la ve para
 * cobrar sin leer datos clínicos. Tiene tres estados:
 *
 *   - pendiente:   se agregan, cambian y quitan renglones;
 *   - registrados: se cerró con renglones; la existencia ya salió (cada
 *                  renglón de su sucursal y consultorio o bodega, del lote
 *                  elegido o del que vence primero) y quedó la partida
 *                  salud.consumo al costo promedio;
 *   - sin_insumos: se cerró vacía; no movió nada.
 *
 * Solo con la lista cerrada se factura (lo exige la Caja de la clínica). Para
 * corregir se reabre: lo que salió vuelve al mismo lote y lugar y la partida
 * se reversa. No se reabre si la cita tiene un cobro vigente.
 *
 * Todo insumo registrado se cobra, al precio de venta del producto al
 * registrarlo; aquí no se cobra nada: eso es de la caja.
 */
@Singleton
public class SaludSuppliesService {

    public static final String PENDIENTE = "pendiente";
    public static final String REGISTRADOS = "registrados";
    public static final String SIN_INSUMOS = "sin_insumos";

    /** Tipos de movimiento del kárdex y la referencia con que quedan. */
    static final String CONSUMO = "clinical_consumption";
    static final String DEVOLUCION = "clinical_return";
    static final String REF_TYPE = "salud_appointment";
    static final String SOURCE = "salud_consumo";

    private static final BigDecimal MAX_CANTIDAD = new BigDecimal("99999");
    private static final int MAX_KIT = 40;

    private final AppointmentRepository appointments;
    private final AppointmentRowRepository rows;
    private final AppointmentSupplyRepository supplies;
    private final TypeSupplyRepository kits;
    private final AppointmentTypeRepository types;
    private final ChargeRepository charges;
    private final ResourceRepository resources;
    private final PatientRowRepository patients;
    private final ProductRepository products;
    private final BranchRepository branches;
    private final StockLocationRepository locations;
    private final StockLotRepository lots;
    private final StockMovementRepository movements;
    private final UserRepository users;
    private final StockService stock;
    private final PostingService posting;
    private final JournalEntryRepository entries;
    private final PatientVaccineRepository vaccines;
    private final AccessLogRepository accessLog;
    private final TenantContext tenant;

    public SaludSuppliesService(AppointmentRepository appointments, AppointmentRowRepository rows,
                                AppointmentSupplyRepository supplies,
                                TypeSupplyRepository kits, AppointmentTypeRepository types, ChargeRepository charges, ResourceRepository resources, PatientRowRepository patients,
                                ProductRepository products, BranchRepository branches,
                                StockLocationRepository locations, StockLotRepository lots,
                                StockMovementRepository movements, UserRepository users, StockService stock,
                                PostingService posting, JournalEntryRepository entries,
                                PatientVaccineRepository vaccines, AccessLogRepository accessLog, TenantContext tenant) {
        this.appointments = appointments;
        this.rows = rows;
        this.supplies = supplies;
        this.kits = kits;
        this.types = types;
        this.charges = charges;
        this.resources = resources;
        this.patients = patients;
        this.products = products;
        this.branches = branches;
        this.locations = locations;
        this.lots = lots;
        this.movements = movements;
        this.users = users;
        this.stock = stock;
        this.posting = posting;
        this.entries = entries;
        this.vaccines = vaccines;
        this.accessLog = accessLog;
        this.tenant = tenant;
    }

    // ── Consulta ─────────────────────────────────────────────────────────

    /** La lista de la cita. La ve quien registra insumos y quien cobra. */
    @Transactional
    public SuppliesDtos.SuppliesView list(SaludAccess.Actor actor, Long appointmentId) {
        if (!actor.can(BILLING, VER)) actor.require(SUPPLIES, VER);
        return view(actor, cita(appointmentId));
    }

    // ── Renglones ────────────────────────────────────────────────────────

    @Transactional
    public SuppliesDtos.SuppliesView add(SaludAccess.Actor actor, Long appointmentId, SuppliesDtos.SupplyRequest req) {
        actor.require(SUPPLIES, CREAR);
        Appointment a = cita(appointmentId);
        abierta(a);
        Product p = insumo(req.productId());
        BigDecimal cantidad = SuppliesRules.cantidad(req.quantity(), MAX_CANTIDAD);
        Lugar l = lugar(req.branchId(), req.locationId(), a, actor);
        StockLot lote = lote(p, req.lotId());
        Long loteId = lote == null ? null : lote.getId();

        // El mismo producto, del mismo lugar y lote, suma al renglón que ya está.
        AppointmentSupply s = supplies.findByAppointmentIdAndCompanyIdOrderById(a.getId(), a.getCompanyId()).stream()
                .filter(x -> x.getProductId().equals(p.getId()) && x.getBranchId().equals(l.branch().getId())
                        && Objects.equals(x.getLocationId(), idDe(l.location())) && Objects.equals(x.getLotId(), loteId))
                .findFirst().orElse(null);
        if (s != null) {
            s.setQuantity(SuppliesRules.cantidad(s.getQuantity().add(cantidad), MAX_CANTIDAD));
            if (blank(req.notes()) != null) s.setNotes(blank(req.notes()));
            s.setUpdatedAt(Instant.now());
            supplies.update(s);
        } else {
            supplies.save(nuevo(a, p, cantidad, l, loteId, blank(req.notes()), actor));
        }
        return view(actor, a);
    }

    private static AppointmentSupply nuevo(Appointment a, Product p, BigDecimal cantidad, Lugar l, @Nullable Long loteId,
                                           @Nullable String notas, SaludAccess.Actor actor) {
        AppointmentSupply s = new AppointmentSupply();
        s.setCompanyId(a.getCompanyId());
        s.setAppointmentId(a.getId());
        s.setProductId(p.getId());
        s.setQuantity(cantidad);
        s.setUnitPrice(SuppliesRules.precio(p.getPrice()));
        s.setBranchId(l.branch().getId());
        s.setLocationId(idDe(l.location()));
        s.setLotId(loteId);
        s.setNotes(notas);
        s.setCreatedBy(actor.userId());
        s.setCreatedAt(Instant.now());
        return s;
    }

    @Transactional
    public SuppliesDtos.SuppliesView update(SaludAccess.Actor actor, Long supplyId, SuppliesDtos.SupplyRequest req) {
        actor.require(SUPPLIES, CREAR);
        AppointmentSupply s = renglon(supplyId);
        Appointment a = cita(s.getAppointmentId());
        abierta(a);
        Product p = insumo(req.productId());
        Lugar l = lugar(req.branchId(), req.locationId(), a, actor);
        StockLot lote = lote(p, req.lotId());
        if (!p.getId().equals(s.getProductId())) {
            s.setProductId(p.getId());
            s.setUnitPrice(SuppliesRules.precio(p.getPrice()));
        }
        s.setQuantity(SuppliesRules.cantidad(req.quantity(), MAX_CANTIDAD));
        s.setBranchId(l.branch().getId());
        s.setLocationId(idDe(l.location()));
        s.setLotId(lote == null ? null : lote.getId());
        s.setNotes(blank(req.notes()));
        s.setUpdatedAt(Instant.now());
        supplies.update(s);
        return view(actor, a);
    }

    @Transactional
    public SuppliesDtos.SuppliesView remove(SaludAccess.Actor actor, Long supplyId) {
        actor.require(SUPPLIES, CREAR);
        AppointmentSupply s = renglon(supplyId);
        Appointment a = cita(s.getAppointmentId());
        abierta(a);
        supplies.delete(s);
        return view(actor, a);
    }

    // ── Kit del tipo de cita (fase 2d) ───────────────────────────────────

    /**
     * Aplica el kit del tipo de cita: agrega los insumos del kit que aún no
     * están en la lista, con su cantidad, del lugar sugerido y con el lote que
     * vence primero. Es un atajo: después se ajusta como cualquier renglón.
     */
    @Transactional
    public SuppliesDtos.SuppliesView applyKit(SaludAccess.Actor actor, Long appointmentId) {
        actor.require(SUPPLIES, CREAR);
        Appointment a = cita(appointmentId);
        abierta(a);
        List<TypeSupply> kit = kits.findByTypeIdAndCompanyIdOrderByPosition(a.getTypeId(), a.getCompanyId());
        if (kit.isEmpty()) {
            throw new IllegalStateException("El tipo de cita no tiene kit de insumos. "
                    + "Se arma en Agenda → Configuración → Tipos de cita.");
        }
        Map<Long, Product> prods = productosDelKit(kit);
        List<Long> enLista = supplies.findByAppointmentIdAndCompanyIdOrderById(a.getId(), a.getCompanyId()).stream()
                .map(AppointmentSupply::getProductId).toList();
        List<Long> faltan = ConsumoRules.faltanDelKit(usables(kit, prods), enLista);
        if (faltan.isEmpty()) throw new IllegalStateException("Todo lo del kit ya está en la lista.");
        Lugar l = sugerido(a, actor);
        if (l == null) throw new IllegalStateException("Indica de qué sucursal salen los insumos.");
        for (TypeSupply k : kit) {
            if (!faltan.contains(k.getProductId())) continue;
            supplies.save(nuevo(a, prods.get(k.getProductId()), SuppliesRules.cantidad(k.getQuantity(), MAX_CANTIDAD),
                    l, null, null, actor));
        }
        return view(actor, a);
    }

    /** El kit de un tipo de cita. Lo ve quien configura la agenda o registra insumos. */
    @Transactional
    public List<SuppliesDtos.KitItemView> kit(SaludAccess.Actor actor, Long typeId) {
        if (!actor.can(AGENDA_CONFIG, VER)) actor.require(SUPPLIES, VER);
        tipo(typeId);
        return kitView(typeId);
    }

    /** Reemplaza el kit de un tipo de cita. Solo insumos (productos con existencias), sin repetir. */
    @Transactional
    public List<SuppliesDtos.KitItemView> saveKit(SaludAccess.Actor actor, Long typeId, SuppliesDtos.KitRequest req) {
        actor.require(AGENDA_CONFIG, EDITAR);
        tipo(typeId);
        Long companyId = tenant.getCompanyId();
        List<SuppliesDtos.KitItemRequest> items = req.items() == null ? List.of() : req.items();
        if (items.size() > MAX_KIT) throw new IllegalStateException("El kit admite hasta " + MAX_KIT + " insumos.");
        Long repetido = ConsumoRules.repetido(items.stream().map(SuppliesDtos.KitItemRequest::productId).toList());
        if (repetido != null) {
            String nombre = products.findByIdAndCompanyId(repetido, companyId).map(Product::getName).orElse("Un insumo");
            throw new IllegalStateException(nombre + " está dos veces en el kit: deja un solo renglón con la cantidad total.");
        }
        Map<Long, BigDecimal> cantidades = new LinkedHashMap<>();
        for (SuppliesDtos.KitItemRequest it : items) {
            Product p = insumo(it.productId());
            cantidades.put(p.getId(), SuppliesRules.cantidad(it.quantity(), MAX_CANTIDAD));
        }

        // Se actualiza en su lugar lo que sigue, se quita lo que salió y se
        // agrega lo nuevo (el producto es único por tipo de cita).
        Map<Long, TypeSupply> actuales = new HashMap<>();
        kits.findByTypeIdAndCompanyIdOrderByPosition(typeId, companyId).forEach(k -> actuales.put(k.getProductId(), k));
        for (TypeSupply k : actuales.values()) {
            if (!cantidades.containsKey(k.getProductId())) kits.delete(k);
        }
        int pos = 0;
        for (Map.Entry<Long, BigDecimal> e : cantidades.entrySet()) {
            TypeSupply k = actuales.get(e.getKey());
            if (k == null) {
                k = new TypeSupply();
                k.setCompanyId(companyId);
                k.setTypeId(typeId);
                k.setProductId(e.getKey());
                k.setQuantity(e.getValue());
                k.setPosition(pos++);
                kits.save(k);
            } else {
                k.setQuantity(e.getValue());
                k.setPosition(pos++);
                kits.update(k);
            }
        }
        kits.flush();
        return kitView(typeId);
    }

    private List<SuppliesDtos.KitItemView> kitView(Long typeId) {
        List<TypeSupply> kit = kits.findByTypeIdAndCompanyIdOrderByPosition(typeId, tenant.getCompanyId());
        Map<Long, Product> prods = productosDelKit(kit);
        return kit.stream().map(k -> {
            Product p = prods.get(k.getProductId());
            return new SuppliesDtos.KitItemView(k.getProductId(), p == null ? "" : p.getSku(),
                    p == null ? "Producto " + k.getProductId() : p.getName(), p == null ? null : p.getUnit(),
                    k.getQuantity(), p == null ? null : p.getPrice(),
                    p != null && StockService.tracksStock(p));
        }).toList();
    }

    /** Cuántos insumos del kit faltan en la lista (solo si quien consulta puede aplicarlo). */
    private int kitPendiente(Appointment a, List<AppointmentSupply> renglones) {
        List<TypeSupply> kit = kits.findByTypeIdAndCompanyIdOrderByPosition(a.getTypeId(), a.getCompanyId());
        if (kit.isEmpty()) return 0;
        return ConsumoRules.faltanDelKit(usables(kit, productosDelKit(kit)),
                renglones.stream().map(AppointmentSupply::getProductId).toList()).size();
    }

    private static List<Long> usables(List<TypeSupply> kit, Map<Long, Product> prods) {
        return kit.stream().map(TypeSupply::getProductId)
                .filter(id -> prods.get(id) != null && StockService.tracksStock(prods.get(id))).toList();
    }

    private Map<Long, Product> productosDelKit(List<TypeSupply> kit) {
        Set<Long> ids = kit.stream().map(TypeSupply::getProductId).collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        return products.findByCompanyIdAndIdIn(tenant.getCompanyId(), ids).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    private void tipo(Long typeId) {
        types.findByIdAndCompanyId(typeId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Tipo de cita " + typeId + " no encontrado"));
    }

    // ── Varios insumos de una vez (fase 4: TINO) ─────────────────────────

    /**
     * Cómo quedaría la lista si se agregan estos insumos, sin guardar nada:
     * el lugar sugerido de la cita, el lote que saldría de cada uno (el orden
     * real de una salida), si alcanza contando lo que ya está en la lista, y el
     * precio y el costo. El costo es lo que TINO compara con su tope.
     */
    @Transactional
    public SuppliesDtos.BatchPreview previewBatch(SaludAccess.Actor actor, Long appointmentId, SuppliesDtos.BatchRequest req) {
        actor.require(SUPPLIES, CREAR);
        Appointment a = cita(appointmentId);
        abierta(a);
        sinRepetidos(req);
        Lugar l = sugerido(a, actor);
        if (l == null) throw new IllegalStateException("Indica de qué sucursal salen los insumos.");
        List<AppointmentSupply> lista = supplies.findByAppointmentIdAndCompanyIdOrderById(a.getId(), a.getCompanyId());
        AppointmentRow fila = rows.findByIdAndCompanyId(a.getId(), a.getCompanyId()).orElse(null);

        List<SuppliesDtos.PreviewItem> items = new ArrayList<>();
        List<String> avisos = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal costo = BigDecimal.ZERO;
        for (SuppliesDtos.BatchItem it : req.items()) {
            Product p = insumo(it.productId());
            BigDecimal cantidad = SuppliesRules.cantidad(it.quantity(), MAX_CANTIDAD);
            BigDecimal yaEnLista = lista.stream()
                    .filter(s -> s.getProductId().equals(p.getId()) && s.getBranchId().equals(l.branch().getId())
                            && Objects.equals(s.getLocationId(), idDe(l.location())))
                    .map(AppointmentSupply::getQuantity).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal hay = stock.available(p, l.branch(), null, l.location());
            boolean falta = hay.compareTo(cantidad.add(yaEnLista)) < 0;
            List<SuppliesDtos.PreviewLot> lotes = stock.fefoPlan(p, l.branch(), l.location(), cantidad.add(yaEnLista)).stream()
                    .map(t -> new SuppliesDtos.PreviewLot(t.code(), t.expiry(), t.quantity())).toList();
            BigDecimal precio = SuppliesRules.precio(p.getPrice());
            BigDecimal unitario = SuppliesRules.costoUnitario(p.getAvgCost(), p.getCost());
            BigDecimal importe = precio.multiply(cantidad).setScale(2, RoundingMode.HALF_UP);
            BigDecimal suCosto = unitario.multiply(cantidad).setScale(2, RoundingMode.HALF_UP);
            total = total.add(importe);
            costo = costo.add(suCosto);
            if (falta) {
                avisos.add("De " + p.getName() + " hay " + SuppliesRules.plano(hay) + " en " + StockService.lugar(l.branch(), l.location())
                        + " y con esto la lista pide " + SuppliesRules.plano(cantidad.add(yaEnLista))
                        + ": se puede registrar, pero no se podrá cerrar la lista hasta reabastecer.");
            }
            items.add(new SuppliesDtos.PreviewItem(p.getId(), p.getSku(), p.getName(), p.getUnit(), cantidad, yaEnLista,
                    hay, falta, lotes, precio, importe, unitario, suCosto));
        }
        return new SuppliesDtos.BatchPreview(a.getId(), a.getStartsAt(), fila == null ? "" : fila.getPatientName(),
                fila == null ? null : fila.getTypeName(), a.getStatus(), a.getSuppliesStatus(),
                l.branch().getName(), l.location() == null ? null : l.location().getName(),
                items, total.setScale(2, RoundingMode.HALF_UP), costo.setScale(2, RoundingMode.HALF_UP), avisos);
    }

    /**
     * Agrega varios insumos a la lista de la cita, del lugar sugerido y con el
     * lote que vence primero: todos o ninguno. No cierra la lista: la
     * existencia sale cuando alguien la cierra.
     */
    @Transactional
    public SuppliesDtos.SuppliesView addBatch(SaludAccess.Actor actor, Long appointmentId, SuppliesDtos.BatchRequest req) {
        actor.require(SUPPLIES, CREAR);
        sinRepetidos(req);
        SuppliesDtos.SuppliesView v = null;
        for (SuppliesDtos.BatchItem it : req.items()) {
            v = add(actor, appointmentId, new SuppliesDtos.SupplyRequest(it.productId(), it.quantity(), null, null, null, null));
        }
        return v;
    }

    private void sinRepetidos(SuppliesDtos.BatchRequest req) {
        Long repetido = ConsumoRules.repetido(req.items().stream().map(SuppliesDtos.BatchItem::productId).toList());
        if (repetido != null) {
            String nombre = products.findByIdAndCompanyId(repetido, tenant.getCompanyId()).map(Product::getName).orElse("Un insumo");
            throw new IllegalStateException(nombre + " viene dos veces: deja un solo renglón con la cantidad total.");
        }
    }

    // ── Trazabilidad (fase 3) ────────────────────────────────────────────

    /**
     * A qué pacientes se les aplicó un lote: las citas cuya lista de insumos
     * sacó algo de él (neto de lo devuelto al reabrir). Son datos clínicos:
     * pide `clinical_record|ver`, con el token que sea (también el de TINO).
     */
    @Transactional
    public List<SuppliesDtos.LotPatient> lotPatients(SaludAccess.Actor actor, Long lotId) {
        actor.require(CLINICAL, VER);
        Long companyId = tenant.getCompanyId();
        lots.findByIdAndCompanyId(lotId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Lote " + lotId + " no encontrado"));
        Map<String, BigDecimal> neto = new LinkedHashMap<>();
        Map<String, StockMovement> muestra = new HashMap<>();
        for (StockMovement m : movements.trazaDelLote(companyId, lotId)) {
            if (!REF_TYPE.equals(m.getRefType()) || m.getRefId() == null) continue;
            neto.merge(m.getRefId(), m.getQuantity(), BigDecimal::add);
            muestra.putIfAbsent(m.getRefId(), m);
        }
        List<SuppliesDtos.LotPatient> out = new ArrayList<>();
        for (Map.Entry<String, BigDecimal> e : neto.entrySet()) {
            if (e.getValue().signum() >= 0) continue;
            Long citaId = SuppliesRules.citaDeRef(e.getKey());
            if (citaId == null) continue;
            AppointmentRow r = rows.findByIdAndCompanyId(citaId, companyId).orElse(null);
            if (r == null) continue;
            StockMovement m = muestra.get(e.getKey());
            out.add(new SuppliesDtos.LotPatient(r.getId(), r.getStartsAt(), r.getPatientId(), r.getPatientName(),
                    r.getRecordNumber(), r.getProfessionalName(), e.getValue().negate(),
                    m.getBranch() == null ? null : m.getBranch().getName(),
                    m.getLocation() == null ? null : m.getLocation().getName()));
        }
        out.sort(java.util.Comparator.comparing(SuppliesDtos.LotPatient::startsAt).reversed());
        return out;
    }

    // ── Cerrar y reabrir ─────────────────────────────────────────────────

    /**
     * Cierra la lista. Con renglones, descuenta la existencia y registra la
     * partida; con `none`, deja constancia de que no se usó nada. Todo o nada:
     * si un renglón no tiene existencia, no se mueve ninguno.
     */
    @Transactional
    public SuppliesDtos.SuppliesView close(SaludAccess.Actor actor, Long appointmentId, SuppliesDtos.CloseRequest req) {
        actor.require(SUPPLIES, CREAR);
        Appointment a = cita(appointmentId);
        abierta(a);
        List<AppointmentSupply> renglones = supplies.findByAppointmentIdAndCompanyIdOrderById(a.getId(), a.getCompanyId());
        if (Boolean.TRUE.equals(req.none())) {
            if (!renglones.isEmpty()) {
                throw new IllegalStateException("La lista tiene " + renglones.size()
                        + " insumo(s): quítalos o ciérrala con ellos.");
            }
            a.setSuppliesStatus(SIN_INSUMOS);
        } else {
            if (renglones.isEmpty()) {
                throw new IllegalStateException("La lista está vacía: agrega los insumos o marca «No se usaron insumos».");
            }
            consumir(a, renglones, usuario(actor));
            a.setSuppliesStatus(REGISTRADOS);
        }
        a.setSuppliesClosedBy(actor.userId());
        a.setSuppliesClosedAt(Instant.now());
        a.setUpdatedAt(Instant.now());
        appointments.update(a);
        appointments.flush();
        if (REGISTRADOS.equals(a.getSuppliesStatus())) vacunasAlCarnet(a, renglones, actor.userId());
        return view(actor, a);
    }

    /**
     * Reabre la lista para corregirla: devuelve al mismo lote y lugar lo que
     * salió y reversa la partida. No con un cobro vigente: la factura ya
     * incluye esos insumos.
     */
    @Transactional
    public SuppliesDtos.SuppliesView reopen(SaludAccess.Actor actor, Long appointmentId, SuppliesDtos.ReopenRequest req) {
        actor.require(SUPPLIES, EDITAR);
        Appointment a = cita(appointmentId);
        if (PENDIENTE.equals(a.getSuppliesStatus())) {
            throw new IllegalStateException("La lista de insumos ya está abierta.");
        }
        if (cobrada(a)) {
            throw new IllegalStateException("La cita ya está cobrada: anula el cobro antes de corregir los insumos.");
        }
        String motivo = blank(req.reason());
        if (motivo == null) throw new IllegalStateException("Indica el motivo para reabrir la lista.");
        if (REGISTRADOS.equals(a.getSuppliesStatus())) {
            devolver(a, usuario(actor), motivo);
            for (AppointmentSupply s : supplies.findByAppointmentIdAndCompanyIdOrderById(a.getId(), a.getCompanyId())) {
                s.setUnitCost(null);
                supplies.update(s);
            }
        }
        a.setSuppliesStatus(PENDIENTE);
        a.setSuppliesClosedBy(null);
        a.setSuppliesClosedAt(null);
        a.setUpdatedAt(Instant.now());
        appointments.update(a);
        appointments.flush();
        return view(actor, a);
    }

    // ── Existencias y partida ────────────────────────────────────────────

    private void consumir(Appointment a, List<AppointmentSupply> renglones, @Nullable User user) {
        Long companyId = a.getCompanyId();
        Map<Long, Product> prods = productos(renglones);
        Map<Long, Branch> sucursales = new HashMap<>();
        Map<Long, StockLocation> lugares = new HashMap<>();
        Map<Long, StockLot> lotesPorId = new HashMap<>();
        for (AppointmentSupply s : renglones) {
            sucursales.computeIfAbsent(s.getBranchId(), this::sucursal);
            if (s.getLocationId() != null) lugares.computeIfAbsent(s.getLocationId(), this::ubicacion);
            if (s.getLotId() != null) lotesPorId.computeIfAbsent(s.getLotId(), id -> lots.findByIdAndCompanyId(id, companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Lote " + id + " no encontrado")));
        }

        // Primero se revisa todo junto (el mismo insumo en dos renglones suma):
        // un mensaje claro y ningún movimiento a medias.
        Map<String, BigDecimal> pedido = new LinkedHashMap<>();
        Map<String, AppointmentSupply> muestra = new HashMap<>();
        for (AppointmentSupply s : renglones) {
            String k = SuppliesRules.clave(s.getProductId(), s.getBranchId(), s.getLocationId(), s.getLotId());
            pedido.merge(k, s.getQuantity(), BigDecimal::add);
            muestra.putIfAbsent(k, s);
        }
        stock.lock(renglones.stream().map(AppointmentSupply::getProductId).toList());
        for (Map.Entry<String, BigDecimal> e : pedido.entrySet()) {
            AppointmentSupply s = muestra.get(e.getKey());
            Product p = prods.get(s.getProductId());
            Branch b = sucursales.get(s.getBranchId());
            StockLocation l = s.getLocationId() == null ? null : lugares.get(s.getLocationId());
            StockLot lote = s.getLotId() == null ? null : lotesPorId.get(s.getLotId());
            BigDecimal hay = stock.available(p, b, lote == null ? null : lote.getCode(), l);
            if (hay.compareTo(e.getValue()) < 0) {
                throw new IllegalStateException("Existencias insuficientes de " + p.getName()
                        + (lote == null ? "" : " (lote " + lote.getCode() + ")") + " en " + StockService.lugar(b, l)
                        + ": hay " + SuppliesRules.plano(hay) + " y se usaron " + SuppliesRules.plano(e.getValue())
                        + ". Reabastece el consultorio o cambia de dónde sale.");
            }
        }

        String ref = ref(a);
        BigDecimal costo = BigDecimal.ZERO;
        for (AppointmentSupply s : renglones) {
            Product p = prods.get(s.getProductId());
            StockLot lote = s.getLotId() == null ? null : lotesPorId.get(s.getLotId());
            stock.move(p, sucursales.get(s.getBranchId()), user, CONSUMO, s.getQuantity().negate(), REF_TYPE, ref,
                    lote == null ? null : new StockService.LotRef(lote.getId(), lote.getCode(), lote.getExpiry()),
                    s.getLocationId() == null ? null : lugares.get(s.getLocationId()));
            BigDecimal unitario = SuppliesRules.costoUnitario(p.getAvgCost(), p.getCost());
            s.setUnitCost(unitario);
            supplies.update(s);
            costo = costo.add(unitario.multiply(s.getQuantity()));
        }
        costo = costo.setScale(2, RoundingMode.HALF_UP);
        if (costo.signum() > 0) {
            String paciente = patients.findByIdAndCompanyId(a.getPatientId(), companyId).map(r -> r.getName()).orElse("");
            posting.postCase(PostingCase.SALUD_CONSUMO, SOURCE, a.getId(), LocalDate.now(StockService.GUATEMALA),
                    "Insumos de la cita " + ref + (paciente.isEmpty() ? "" : " · " + paciente), ref, paciente,
                    Map.of("costo", costo), null, null);
        }
    }

    /** De qué lotes salió cada (producto, sucursal, lugar), según el kárdex de la cita. */
    private Map<String, Map<Long, SuppliesDtos.UsedLot>> lotesUsados(Appointment a) {
        Map<String, Map<Long, SuppliesDtos.UsedLot>> usados = new HashMap<>();
        for (StockMovement m : movements.deReferencia(a.getCompanyId(), REF_TYPE, ref(a))) {
            String k = SuppliesRules.clave(m.getProduct().getId(), m.getBranch().getId(), idDe(m.getLocation()), null);
            StockLot l = m.getLot();
            long loteKey = l == null ? 0L : l.getId();
            usados.computeIfAbsent(k, x -> new LinkedHashMap<>()).merge(loteKey,
                    new SuppliesDtos.UsedLot(l == null ? null : l.getId(), l == null ? null : l.getCode(),
                            l == null ? null : l.getExpiry(), m.getQuantity().negate()),
                    (x, y) -> new SuppliesDtos.UsedLot(x.lotId(), x.code(), x.expiry(), x.quantity().add(y.quantity())));
        }
        return usados;
    }

    // ── Carnet de vacunas ────────────────────────────────────────────────

    /**
     * Cada renglón con un producto marcado «Es vacuna» queda en el carnet del
     * paciente, con el lote del que salió y la fecha de la cita: uno por
     * renglón. Si la lista se reabrió y se vuelve a cerrar, se actualiza el
     * mismo registro y se conservan la dosis y las notas que haya puesto el
     * médico. Si el renglón se quitó, su vacuna ya salió del carnet con él.
     */
    private void vacunasAlCarnet(Appointment a, List<AppointmentSupply> renglones, @Nullable Long userId) {
        Long companyId = a.getCompanyId();
        Map<Long, Product> prods = productos(renglones);
        Map<Long, PatientVaccine> yaEstan = new HashMap<>();
        for (PatientVaccine v : vaccines.findByCompanyIdAndAppointmentId(companyId, a.getId())) {
            if (v.fromSupplies()) yaEstan.put(v.getAppointmentSupplyId(), v);
        }
        if (yaEstan.isEmpty() && renglones.stream().noneMatch(s -> esVacuna(prods.get(s.getProductId())))) return;

        Map<String, Map<Long, SuppliesDtos.UsedLot>> usados = lotesUsados(a);
        Instant ahora = Instant.now();
        LocalDate dia = VacunaRules.dia(a.getStartsAt(), ahora);
        Set<Long> vigentes = new java.util.HashSet<>();
        for (AppointmentSupply s : renglones) {
            Product p = prods.get(s.getProductId());
            if (!esVacuna(p)) continue;
            vigentes.add(s.getId());
            Map<Long, SuppliesDtos.UsedLot> deAhi = usados.getOrDefault(
                    SuppliesRules.clave(s.getProductId(), s.getBranchId(), s.getLocationId(), null), Map.of());
            VacunaRules.Lote lote = VacunaRules.lote(SuppliesRules.lotesDelRenglon(s, renglones, deAhi));
            PatientVaccine v = yaEstan.get(s.getId());
            boolean nueva = v == null;
            if (nueva) {
                v = new PatientVaccine();
                v.setPatientId(a.getPatientId());
                v.setCompanyId(companyId);
                v.setAppointmentId(a.getId());
                v.setAppointmentSupplyId(s.getId());
                v.setCreatedBy(userId);
                v.setCreatedAt(ahora);
            }
            v.setVaccine(VacunaRules.nombre(p.getName()));
            v.setProductId(p.getId());
            v.setAppliedOn(dia);
            v.setLotId(lote.lotId());
            v.setLotCode(lote.code());
            v.setLotExpiry(lote.expiry());
            if (nueva) vaccines.save(v); else vaccines.update(v);
        }
        // Un renglón que dejó de ser vacuna (se cambió el producto) sale del carnet.
        yaEstan.forEach((supplyId, v) -> { if (!vigentes.contains(supplyId)) vaccines.delete(v); });

        // El carnet es dato clínico: queda en la bitácora quién lo modificó.
        AccessLog l = new AccessLog();
        l.setCompanyId(companyId);
        l.setPatientId(a.getPatientId());
        l.setUserId(userId);
        l.setAction(PatientService.EDITAR_CLINICO);
        l.setOccurredAt(ahora);
        accessLog.save(l);
    }

    private static boolean esVacuna(@Nullable Product p) {
        return p != null && p.isVaccine();
    }

    /** Lo que salió con la referencia de la cita, neto, vuelve a su lote y lugar. */
    private void devolver(Appointment a, @Nullable User user, String motivo) {
        String ref = ref(a);
        Map<String, BigDecimal> neto = new LinkedHashMap<>();
        Map<String, StockMovement> muestra = new HashMap<>();
        for (StockMovement m : movements.deReferencia(a.getCompanyId(), REF_TYPE, ref)) {
            String k = SuppliesRules.clave(m.getProduct().getId(), m.getBranch().getId(),
                    idDe(m.getLocation()), m.getLot() == null ? null : m.getLot().getId());
            neto.merge(k, m.getQuantity(), BigDecimal::add);
            muestra.putIfAbsent(k, m);
        }
        stock.lock(muestra.values().stream().map(m -> m.getProduct().getId()).toList());
        for (Map.Entry<String, BigDecimal> e : neto.entrySet()) {
            if (e.getValue().signum() >= 0) continue;
            StockMovement m = muestra.get(e.getKey());
            StockLot l = m.getLot();
            stock.move(m.getProduct(), m.getBranch(), user, DEVOLUCION, e.getValue().negate(), REF_TYPE, ref,
                    l == null ? null : new StockService.LotRef(l.getId(), l.getCode(), l.getExpiry()), m.getLocation(),
                    m.getUnitCost());
        }
        entries.findByCompanyIdAndSourceTypeAndSourceId(a.getCompanyId(), SOURCE, a.getId()).stream()
                .filter(e -> e.getReversesEntryId() == null && !"void".equals(e.getStatus()))
                .forEach(e -> posting.reverse(e.getId(), "insumos reabiertos: " + motivo));
    }

    // ── Vista ────────────────────────────────────────────────────────────

    private SuppliesDtos.SuppliesView view(SaludAccess.Actor actor, Appointment a) {
        Long companyId = a.getCompanyId();
        List<AppointmentSupply> renglones = supplies.findByAppointmentIdAndCompanyIdOrderById(a.getId(), companyId);
        Map<Long, Product> prods = productos(renglones);
        Map<Long, Branch> sucursales = new HashMap<>();
        Map<Long, StockLocation> lugares = new HashMap<>();
        Map<Long, StockLot> lotesPorId = new HashMap<>();
        Map<Long, String> nombres = new HashMap<>();
        for (AppointmentSupply s : renglones) {
            sucursales.computeIfAbsent(s.getBranchId(), id -> branches.findByIdAndCompanyId(id, companyId).orElse(null));
            if (s.getLocationId() != null) {
                lugares.computeIfAbsent(s.getLocationId(), id -> locations.findByIdAndCompanyId(id, companyId).orElse(null));
            }
            if (s.getLotId() != null) {
                lotesPorId.computeIfAbsent(s.getLotId(), id -> lots.findByIdAndCompanyId(id, companyId).orElse(null));
            }
            if (s.getCreatedBy() != null) nombres.computeIfAbsent(s.getCreatedBy(), this::nombre);
        }
        String estado = a.getSuppliesStatus() == null ? PENDIENTE : a.getSuppliesStatus();
        boolean abierta = PENDIENTE.equals(estado);

        // Con la lista cerrada: de qué lotes salió cada (producto, lugar).
        Map<String, Map<Long, SuppliesDtos.UsedLot>> usados = REGISTRADOS.equals(estado) ? lotesUsados(a) : Map.of();

        List<SuppliesDtos.SupplyView> items = new ArrayList<>();
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal costo = BigDecimal.ZERO;
        for (AppointmentSupply s : renglones) {
            Product p = prods.get(s.getProductId());
            Branch b = sucursales.get(s.getBranchId());
            StockLocation l = s.getLocationId() == null ? null : lugares.get(s.getLocationId());
            StockLot lote = s.getLotId() == null ? null : lotesPorId.get(s.getLotId());
            BigDecimal disponible = abierta && p != null && b != null
                    ? stock.available(p, b, lote == null ? null : lote.getCode(), l) : null;
            List<SuppliesDtos.UsedLot> usado = List.of();
            if (REGISTRADOS.equals(estado)) {
                Map<Long, SuppliesDtos.UsedLot> deAhi = usados.getOrDefault(
                        SuppliesRules.clave(s.getProductId(), s.getBranchId(), s.getLocationId(), null), Map.of());
                usado = SuppliesRules.lotesDelRenglon(s, renglones, deAhi);
            }
            BigDecimal importe = s.getUnitPrice().multiply(s.getQuantity()).setScale(2, RoundingMode.HALF_UP);
            total = total.add(importe);
            if (s.getUnitCost() != null) costo = costo.add(s.getUnitCost().multiply(s.getQuantity()));
            items.add(new SuppliesDtos.SupplyView(s.getId(), s.getProductId(),
                    p == null ? "" : p.getSku(), p == null ? "" : p.getName(), p == null ? null : p.getUnit(),
                    p != null && p.usesLots(), esVacuna(p), s.getQuantity(), s.getUnitPrice(), importe, s.getUnitCost(),
                    s.getBranchId(), b == null ? "" : b.getName(), s.getLocationId(), l == null ? null : l.getName(),
                    s.getLotId(), lote == null ? null : lote.getCode(), lote == null ? null : lote.getExpiry(),
                    disponible, usado, s.getNotes(), s.getCreatedBy() == null ? null : nombres.get(s.getCreatedBy()),
                    s.getCreatedAt()));
        }

        boolean cobrada = cobrada(a);
        boolean cobrable = !CajaRules.NO_COBRABLES.contains(a.getStatus());
        Lugar sugerido = abierta && cobrable ? sugerido(a, actor) : null;
        boolean editable = abierta && cobrable && actor.can(SUPPLIES, CREAR);
        return new SuppliesDtos.SuppliesView(a.getId(), a.getStatus(), estado,
                editable,
                !abierta && !cobrada && actor.can(SUPPLIES, EDITAR),
                cobrada,
                a.getSuppliesClosedBy() == null ? null : nombre(a.getSuppliesClosedBy()),
                a.getSuppliesClosedAt(),
                sugerido == null ? null : sugerido.branch().getId(),
                sugerido == null ? null : sugerido.branch().getName(),
                sugerido == null ? null : idDe(sugerido.location()),
                sugerido == null || sugerido.location() == null ? null : sugerido.location().getName(),
                items, total.setScale(2, RoundingMode.HALF_UP),
                REGISTRADOS.equals(estado) ? costo.setScale(2, RoundingMode.HALF_UP) : null,
                editable ? kitPendiente(a, renglones) : 0);
    }

    // ── De dónde sale ────────────────────────────────────────────────────

    record Lugar(Branch branch, @Nullable StockLocation location) {}

    /**
     * El lugar de un renglón: el que se indica (la ubicación manda sobre la
     * sucursal) o el sugerido por la cita.
     */
    private Lugar lugar(@Nullable Long branchId, @Nullable Long locationId, Appointment a, SaludAccess.Actor actor) {
        if (locationId != null) {
            StockLocation l = ubicacion(locationId);
            if (!l.isActive()) throw new IllegalStateException("«" + l.getName() + "» está desactivado.");
            if (branchId != null && !branchId.equals(l.getBranch().getId())) {
                throw new IllegalStateException("«" + l.getName() + "» no es de esa sucursal.");
            }
            return new Lugar(l.getBranch(), l);
        }
        if (branchId != null) return new Lugar(sucursal(branchId), null);
        Lugar s = sugerido(a, actor);
        if (s == null) throw new IllegalStateException("Indica de qué sucursal salen los insumos.");
        return s;
    }

    /**
     * Por defecto: el consultorio ligado al recurso de la cita; si no tiene, la
     * bodega de la sucursal del recurso; sin recurso, la del usuario; si no, la
     * primera sucursal de la empresa.
     */
    private @Nullable Lugar sugerido(Appointment a, SaludAccess.Actor actor) {
        Long companyId = a.getCompanyId();
        if (a.getResourceId() != null) {
            List<StockLocation> ls = locations.deRecurso(companyId, a.getResourceId());
            if (!ls.isEmpty()) return new Lugar(ls.get(0).getBranch(), ls.get(0));
            Long branchId = resources.findByIdAndCompanyId(a.getResourceId(), companyId).map(r -> r.getBranchId()).orElse(null);
            if (branchId != null) {
                Branch b = branches.findByIdAndCompanyId(branchId, companyId).orElse(null);
                if (b != null) return new Lugar(b, null);
            }
        }
        User u = usuario(actor);
        if (u != null && u.getBranch() != null) return new Lugar(u.getBranch(), null);
        return branches.findByCompanyId(companyId).stream().findFirst().map(b -> new Lugar(b, null)).orElse(null);
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    /** La referencia de los movimientos y la partida: «CITA-15». */
    static String ref(Appointment a) {
        return "CITA-" + a.getId();
    }

    private boolean cobrada(Appointment a) {
        return charges.findByAppointmentIdAndStatus(a.getId(), CajaRules.VIGENTE).isPresent();
    }

    private static void abierta(Appointment a) {
        if (CajaRules.NO_COBRABLES.contains(a.getStatus())) {
            throw new IllegalStateException("La cita está «" + a.getStatus().replace('_', ' ') + "»: no lleva insumos.");
        }
        if (!PENDIENTE.equals(a.getSuppliesStatus())) {
            throw new IllegalStateException("La lista de insumos está cerrada. Para corregirla, reábrela.");
        }
    }

    private Product insumo(Long productId) {
        Product p = products.findByIdAndCompanyId(productId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Producto " + productId + " no encontrado"));
        if (!StockService.tracksStock(p)) {
            throw new IllegalStateException(p.getName() + " no lleva existencias: no es un insumo. "
                    + "Los servicios se cobran en la caja.");
        }
        return p;
    }

    private @Nullable StockLot lote(Product p, @Nullable Long lotId) {
        if (lotId == null) return null;
        if (!p.usesLots()) throw new IllegalStateException(p.getName() + " no maneja lotes.");
        StockLot l = lots.findByIdAndCompanyId(lotId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Lote " + lotId + " no encontrado"));
        if (!l.getProduct().getId().equals(p.getId())) {
            throw new IllegalStateException("El lote " + l.getCode() + " es de otro producto.");
        }
        return l;
    }

    private Map<Long, Product> productos(List<AppointmentSupply> renglones) {
        Set<Long> ids = renglones.stream().map(AppointmentSupply::getProductId).collect(Collectors.toSet());
        if (ids.isEmpty()) return Map.of();
        return products.findByCompanyIdAndIdIn(tenant.getCompanyId(), ids).stream()
                .collect(Collectors.toMap(Product::getId, Function.identity()));
    }

    private Appointment cita(Long id) {
        return appointments.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cita " + id + " no encontrada"));
    }

    private AppointmentSupply renglon(Long id) {
        return supplies.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Insumo " + id + " no encontrado"));
    }

    private Branch sucursal(Long id) {
        return branches.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Sucursal " + id + " no encontrada"));
    }

    private StockLocation ubicacion(Long id) {
        return locations.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Ubicación " + id + " no encontrada"));
    }

    private @Nullable User usuario(SaludAccess.Actor actor) {
        if (actor.userId() == null) return null;
        return users.findByIdAndCompanyId(actor.userId(), tenant.getCompanyId()).orElse(null);
    }

    private String nombre(Long userId) {
        return users.findById(userId).map(User::getName).orElse("");
    }

    private static @Nullable Long idDe(@Nullable StockLocation l) {
        return l == null ? null : l.getId();
    }

    private static @Nullable String blank(@Nullable String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
