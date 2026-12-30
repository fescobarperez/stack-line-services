package com.erp_maya.returns.service;

import com.erp_maya.salud.service.SaludInvoiceService;
import com.erp_maya.receivable.service.ClientAdvanceService;
import com.erp_maya.bank.service.SaleBankService;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.service.FelService;
import com.erp_maya.fel.service.FelSettingsService;
import com.erp_maya.fel.service.FelStatus;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.service.InventoryPostingService;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.invoice.service.InvoiceLooks;
import com.erp_maya.loyalty.service.SaleLoyaltyService;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import com.erp_maya.pos.repository.CashRegisterRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.pos.service.SalePaymentRules;
import com.erp_maya.pos.service.ShiftTotals;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.receivable.repository.PaymentRepository;
import com.erp_maya.returns.domain.CreditNote;
import com.erp_maya.returns.domain.CreditNoteItem;
import com.erp_maya.returns.dto.CreditNoteDtos;
import com.erp_maya.returns.repository.CreditNoteRepository;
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
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Devoluciones: el único lugar donde nace una nota de crédito.
 *
 * Emitirla hace lo contrario de la venta, en la misma transacción:
 *
 *   - Documento: una NCRE en `sales`, ligada a la factura. De ahí la leen, con
 *     su signo, el saldo del cliente, los reportes, el IVA y los proyectos.
 *   - Contabilidad: su partida, con la plantilla de pos.nota_credito.*.
 *   - Inventario: lo devuelto regresa a la sucursal y al lote del que salió.
 *   - Caja: si se devuelve efectivo, sale del turno abierto.
 *   - Puntos: deshace los de la parte devuelta.
 *   - DTE: certifica la NCRE (simulado, como la factura).
 *
 * Los precios, el cliente y la tasa de IVA salen de la venta: ver
 * {@link CreditNoteRules}. Se anula desde Facturación (SaleVoidService).
 */
@Singleton
public class CreditNoteService {

    /** A la cuenta del cliente: baja lo que debe, o le queda a favor. */
    static final String SALDO = "saldo";
    private static final Set<String> MEDIOS_DINERO = Set.copyOf(SalePaymentRules.MEDIOS);

    /** Estos no se acreditan: se anulan. */
    private static final Set<String> NO_ACREDITABLES = Set.of("NCRE", "NDEB", "NABN", "RECI");

    private static final int MAX_OPCIONES = 20;

    private final CreditNoteRepository notes;
    private final SaleRepository sales;
    private final PaymentRepository payments;
    private final CashRegisterRepository registers;
    private final UserRepository users;
    private final ProjectRepositories.Projects projects;
    private final StockService stockService;
    private final InventoryPostingService accounting;
    private final DocumentSequenceService sequences;
    private final PostingService posting;
    private final FelService fel;
    private final SaleLoyaltyService loyalty;
    private final SaleBankService banks;
    private final ClientAdvanceService advances;
    private final SaludInvoiceService salud;
    private final InvoiceLooks looks;
    private final TenantContext tenant;

    public CreditNoteService(CreditNoteRepository notes, SaleRepository sales, PaymentRepository payments,
                             CashRegisterRepository registers, UserRepository users,
                             ProjectRepositories.Projects projects, StockService stockService,
                             InventoryPostingService accounting,
                             DocumentSequenceService sequences, PostingService posting, FelService fel,
                             SaleLoyaltyService loyalty, SaleBankService banks, ClientAdvanceService advances,
                             SaludInvoiceService salud, InvoiceLooks looks, TenantContext tenant) {
        this.looks = looks;
        this.banks = banks;
        this.advances = advances;
        this.salud = salud;
        this.loyalty = loyalty;
        this.notes = notes;
        this.sales = sales;
        this.payments = payments;
        this.registers = registers;
        this.users = users;
        this.projects = projects;
        this.stockService = stockService;
        this.accounting = accounting;
        this.sequences = sequences;
        this.posting = posting;
        this.fel = fel;
        this.tenant = tenant;
    }

    @Transactional
    public Page<CreditNoteDtos.Response> list(Pageable pageable) {
        return notes.recientes(tenant.getCompanyId(), pageable)
                .map(CreditNoteService::toResponse);
    }

    @Transactional
    public CreditNoteDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    /** Ventas a las que se les puede hacer una nota: por número, cliente o NIT, las más recientes primero. */
    @Transactional
    public List<CreditNoteDtos.SaleOption> options(@Nullable String q) {
        String patron = "%" + (q == null ? "" : q.trim().toLowerCase(Locale.ROOT)) + "%";
        return sales.acreditables(tenant.getCompanyId(), patron, Pageable.from(0, MAX_OPCIONES)).stream()
                .map(s -> new CreditNoteDtos.SaleOption(s.getId(), s.visibleNumber(), s.getSaleDate(),
                        s.getClient() != null ? s.getClient().getName() : null, s.getTotal(), s.isCredit()))
                .toList();
    }

    /** Qué queda por devolver de una venta y de qué turnos puede salir el dinero. */
    @Transactional
    public CreditNoteDtos.Returnable returnable(Long saleId, @Nullable Long userId) {
        Long companyId = tenant.getCompanyId();
        Sale s = acreditable(saleId, companyId);
        Anterior a = anterior(s, companyId);
        Map<Long, BigDecimal> netos = CreditNoteRules.netos(a.vendidos(), s.getTotal());

        List<CreditNoteDtos.ReturnableLine> lineas = a.vendidos().stream()
                .map(v -> new CreditNoteDtos.ReturnableLine(v.itemId(), v.productId(), v.nombre(), v.cantidad(),
                        v.devuelto(), v.disponible(), netos.get(v.itemId()), v.unidad()))
                .toList();
        BigDecimal queda = s.getTotal().subtract(a.acreditado()).max(BigDecimal.ZERO);

        List<CreditNoteDtos.Shift> turnos = registers.findByCompanyIdAndStatus(companyId, "open").stream()
                .filter(r -> r.getBusinessDate() == null || LocalDate.now().equals(r.getBusinessDate()))
                .map(r -> new CreditNoteDtos.Shift(r.getId(),
                        r.getCashPoint() != null ? r.getCashPoint().getName() : "Turno " + r.getId(),
                        r.getUser() != null ? r.getUser().getName() : null,
                        r.getBranch() != null ? r.getBranch().getName() : null,
                        userId != null && r.getUser() != null && userId.equals(r.getUser().getId()),
                        r.getOpeningAmount().add(r.getSalesCash()).subtract(r.getRefunds())))
                .sorted(Comparator.comparing((CreditNoteDtos.Shift x) -> !x.own()).thenComparing(CreditNoteDtos.Shift::name))
                .toList();

        return new CreditNoteDtos.Returnable(s.getId(), s.visibleNumber(), s.getDocType(), s.getSaleDate(),
                s.getClient() != null ? s.getClient().getId() : null,
                s.getClient() != null ? s.getClient().getName() : null,
                s.getClient() != null ? s.getClient().getNit() : null,
                s.getBranch().getName(), s.isCredit(), s.getPaymentMethod(), s.getTotal(), s.getTaxRate(),
                a.acreditado(), queda, limiteEnDinero(s, a, companyId).min(queda), lineas, turnos);
    }

    @Transactional
    public CreditNoteDtos.Response create(CreditNoteDtos.Request req, @Nullable Long userId) {
        Long companyId = tenant.getCompanyId();
        // Dos notas de la misma venta a la vez leerían lo mismo por devolver y
        // juntas pasarían de lo vendido: la segunda espera a la primera.
        sales.lockFor(companyId, req.saleId());
        Sale venta = acreditable(req.saleId(), companyId);
        String motivo = req.reason() == null ? "" : req.reason().trim();
        if (motivo.length() < 5) {
            throw new IllegalStateException("Escribe el motivo de la nota (al menos 5 caracteres).");
        }
        String tipo = req.noteType() == null ? "" : req.noteType().trim().toLowerCase(Locale.ROOT);

        Anterior previo = anterior(venta, companyId);
        CreditNoteRules.Nota nota = CreditNoteRules.calcular(tipo, previo.vendidos(), venta.getTotal(),
                previo.acreditado(), venta.getTaxRate(),
                req.items() == null ? null : req.items().stream()
                        .map(i -> new CreditNoteRules.Pedido(i.saleItemId(), i.quantity())).toList(),
                req.amount());

        String medio = medio(req.refundMethod(), venta);
        boolean aSaldo = SALDO.equals(medio);
        if (aSaldo && venta.getClient() == null) {
            throw new IllegalStateException("La venta " + venta.visibleNumber()
                    + " no tiene cliente registrado: no hay a qué cuenta abonar. Devuelve el dinero.");
        }
        if (!aSaldo) {
            BigDecimal limite = limiteEnDinero(venta, previo, companyId);
            if (nota.total().compareTo(limite) > 0) {
                throw new IllegalStateException("La venta " + venta.visibleNumber() + " fue al crédito y de ella solo hay Q "
                        + limite.setScale(2, RoundingMode.HALF_UP).toPlainString()
                        + " pagados por devolver en dinero. Pon la nota a la cuenta del cliente.");
            }
        }
        User user = userId == null ? null : users.findByIdAndCompanyId(userId, companyId).orElse(null);
        CashRegister turno = aSaldo ? null : turno(req.cashRegisterId(), user, medio, companyId);

        Sale doc = sales.save(documento(venta, nota, tipo, motivo, medio, turno, user, companyId));
        String numero = doc.getDocNumber();

        // Lo devuelto regresa a los lotes de los que salió la venta, menos lo
        // que ya regresó con notas anteriores. Un descuento no mueve bodega.
        List<StockMovement> entradas = new ArrayList<>();
        // Por producto y no por renglón: el segundo del mismo producto regresaría a los
        // lotes que ya llenó el primero.
        Map<Product, BigDecimal> devuelto = doc.stockByProduct();
        stockService.lock(devuelto.keySet().stream().map(Product::getId).toList());
        devuelto.forEach((producto, cantidad) -> entradas.addAll(stockService.returnToOrigin(producto, venta.getBranch(), user,
                "return", cantidad, "credit_note", numero,
                new StockService.Origin(venta.getBranch(), "sale", List.of(venta.getDocNumber()),
                        "credit_note", previo.documentos()))));

        if (turno != null) {
            ShiftTotals.devolver(turno, medio, nota.total());
            registers.update(turno);
        }

        contabilizar(doc, venta, nota, medio, aSaldo);
        if (!aSaldo) banks.registrar(doc, SalePaymentRules.porMedio(medio, nota.total().negate()));
        // Lo que la factura le dio a un paciente se le quita en la misma medida.
        salud.facturaAcreditada(venta, doc, previo.acreditado().add(nota.total()).compareTo(venta.getTotal()) >= 0, userId);
        accounting.costOfSale(InventoryPostingService.SALE, doc.getId(),
                "Costo de lo devuelto en " + numero + " · " + venta.getDocNumber(), numero,
                venta.getClient() != null ? venta.getClient().getName() : null, entradas, centroDeCosto(venta));
        loyalty.acreditar(venta, doc, previo.acreditado().add(nota.total()));

        FelDtos.Response dte = fel.certify(new FelDtos.CertifyRequest(doc.getId(), doc.getDocType(), doc.getSeries()));

        CreditNote n = new CreditNote();
        n.setCompanyId(companyId);
        n.setDocNumber(numero);
        n.setDocument(doc);
        n.setSale(venta);
        n.setClient(venta.getClient());
        n.setReturnDate(LocalDate.now());
        n.setReason(motivo);
        n.setRefundMethod(medio);
        n.setStatus("issued");
        n.setNoteType(tipo);
        n.setTicketRef(venta.getDocNumber());
        n.setClientName(venta.getClient() != null ? venta.getClient().getName() : "Consumidor Final");
        n.setClientNit(venta.getClient() != null && venta.getClient().getNit() != null ? venta.getClient().getNit() : "CF");
        n.setCashier(user != null ? user.getName() : null);
        n.setBranchName(venta.getBranch().getName());
        n.setFelStatus(FelStatus.AUTORIZADO.equals(dte.status()) ? "autorizada" : "pendiente");
        n.setFelUuid(dte.uuid());
        n.setTotal(nota.total());
        for (SaleItem i : doc.getItems()) {
            CreditNoteItem ni = new CreditNoteItem();
            ni.setProduct(i.getProduct());
            ni.setItemName(i.description());
            ni.setQuantity(i.getQuantity());
            ni.setUnitName(i.unitLabel());
            ni.setUnitPrice(i.getLineTotal().divide(i.getQuantity(), 2, RoundingMode.HALF_UP));
            ni.setLineTotal(i.getLineTotal());
            n.addItem(ni);
        }
        return toResponse(notes.save(n));
    }

    /** El documento NCRE que emitió la nota; nulo en las anteriores a la 118. */
    @Transactional
    public @Nullable Long documentOf(Long id) {
        CreditNote n = find(id);
        return n.getDocument() == null ? null : n.getDocument().getId();
    }

    /** Solo simulado: una nota que se certifica de verdad la reenvía {@link FelService#reenviarDeVenta}. */
    @Transactional
    public CreditNoteDtos.Response retryFel(Long id, CreditNoteDtos.FelRequest req) {
        CreditNote note = find(id);
        if (!FelSettingsService.SIMULADO.equals(fel.modo())) {
            throw new IllegalStateException("La nota " + note.getDocNumber() + " no tiene un DTE por certificar.");
        }
        String status = req != null && req.felStatus() != null && !req.felStatus().isBlank()
                ? req.felStatus() : "autorizada";
        note.setFelStatus(status);
        if ("autorizada".equals(status)) {
            note.setFelUuid(req != null && req.felUuid() != null ? req.felUuid() : UUID.randomUUID().toString());
            note.setFelError(null);
        } else if (req != null) {
            note.setFelError(req.felError());
        }
        return toResponse(notes.update(note));
    }

    // ── Interno ──────────────────────────────────────────────────────────

    private CreditNote find(Long id) {
        return notes.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Nota de crédito " + id + " no encontrada"));
    }

    private Sale acreditable(Long saleId, Long companyId) {
        Sale s = sales.findByIdAndCompanyId(saleId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Venta " + saleId + " no encontrada"));
        if ("cancelled".equalsIgnoreCase(s.getStatus())) {
            throw new IllegalStateException("La venta " + s.visibleNumber() + " está anulada; no hay nada que devolver.");
        }
        if (NO_ACREDITABLES.contains(s.getDocType())) {
            throw new IllegalStateException(s.visibleNumber()
                    + " no es una factura. Para dejar sin efecto una nota, anúlala en Facturación.");
        }
        fel.modoDeNota(saleId, "NCRE");   // Lanza si la SAT no la aceptaría: mejor antes de llenarla.
        return s;
    }

    /**
     * Lo que ya se hizo con una venta.
     *
     * @param acreditado suma de sus notas vigentes
     * @param enDinero   de eso, lo que se devolvió en dinero y no a la cuenta
     * @param documentos números de esas notas, para no devolver dos veces al mismo lote
     */
    private record Anterior(List<CreditNoteRules.Vendido> vendidos, BigDecimal acreditado,
                            BigDecimal enDinero, List<String> documentos) {}

    private Anterior anterior(Sale venta, Long companyId) {
        List<Sale> previas = sales.findByCompanyIdAndRelatedSaleIdAndStatusNot(companyId, venta.getId(), "cancelled")
                .stream().filter(x -> x.getSignedTotal() != null ? x.getSignedTotal().signum() < 0
                        : "NCRE".equals(x.getDocType())).toList();

        BigDecimal acreditado = BigDecimal.ZERO;
        BigDecimal enDinero = BigDecimal.ZERO;
        List<String> documentos = new ArrayList<>();
        Map<Long, BigDecimal> porRenglon = new HashMap<>();
        Map<Long, BigDecimal> existenciaPorRenglon = new HashMap<>();
        Map<Long, BigDecimal> porProducto = new HashMap<>();
        for (Sale p : previas) {
            acreditado = acreditado.add(p.getTotal());
            if (!p.isCredit()) enDinero = enDinero.add(p.getTotal());
            documentos.add(p.getDocNumber());
            for (SaleItem i : p.getItems()) {
                if (i.getRelatedItemId() != null) {
                    porRenglon.merge(i.getRelatedItemId(), i.getQuantity(), BigDecimal::add);
                    existenciaPorRenglon.merge(i.getRelatedItemId(), i.getStockQuantity(), BigDecimal::add);
                } else if (i.getProduct() != null) porProducto.merge(i.getProduct().getId(), i.getQuantity(), BigDecimal::add);
            }
        }
        // Notas anteriores a la 118: no acreditaron dinero, pero las que decían
        // de qué venta eran sí regresaron sus existencias.
        for (CreditNote n : notes.findByCompanyIdAndSaleId(companyId, venta.getId())) {
            if (n.getDocument() != null || "cancelled".equalsIgnoreCase(n.getStatus())) continue;
            documentos.add(n.getDocNumber());
            for (CreditNoteItem i : n.getItems()) {
                if (i.getProduct() != null) porProducto.merge(i.getProduct().getId(), i.getQuantity(), BigDecimal::add);
            }
        }

        List<CreditNoteRules.Vendido> vendidos = venta.getItems().stream()
                .sorted(Comparator.comparing(SaleItem::getId))
                .map(i -> new CreditNoteRules.Vendido(i.getId(), i.description(),
                        i.getProduct() != null ? i.getProduct().getId() : null, i.getQuantity(), i.getLineTotal(),
                        porRenglon.getOrDefault(i.getId(), BigDecimal.ZERO), i.unitLabel(), i.getStockQuantity(),
                        existenciaPorRenglon.getOrDefault(i.getId(), BigDecimal.ZERO)))
                .toList();
        if (!porProducto.isEmpty()) {
            Map<Long, BigDecimal> extra = CreditNoteRules.repartirPorProducto(vendidos, porProducto);
            // De antes de las unidades de venta: lo devuelto y lo que volvió a la existencia son lo mismo.
            vendidos = vendidos.stream().map(v -> v.conDevuelto(extra.getOrDefault(v.itemId(), BigDecimal.ZERO))).toList();
        }
        return new Anterior(vendidos, acreditado, enDinero, documentos);
    }

    /** De una venta al crédito solo se devuelve en dinero lo que el cliente ya pagó de ella. */
    private BigDecimal limiteEnDinero(Sale venta, Anterior previo, Long companyId) {
        if (!venta.isCredit()) return venta.getTotal();
        BigDecimal pagado = payments.paidForSale(companyId, venta.getId());
        return (pagado == null ? BigDecimal.ZERO : pagado).add(advances.aplicadoA(venta.getId())).subtract(previo.enDinero()).max(BigDecimal.ZERO);
    }

    /** El medio pedido, o el de la venta: al crédito, a la cuenta; con varios medios, efectivo. */
    static String medio(@Nullable String pedido, Sale venta) {
        String m = pedido == null ? "" : pedido.trim().toLowerCase(Locale.ROOT);
        if (m.isEmpty()) {
            if (venta.isCredit()) return SALDO;
            return SalePaymentRules.porMedio(venta.getPaymentMethod(), BigDecimal.ONE).entrySet().stream()
                    .filter(e -> e.getValue().signum() > 0).map(Map.Entry::getKey).findFirst()
                    .orElse(SalePaymentRules.EFECTIVO);
        }
        if (!SALDO.equals(m) && !MEDIOS_DINERO.contains(m)) {
            throw new IllegalStateException("Forma de devolución no reconocida: " + pedido
                    + ". Usa efectivo, tarjeta, transferencia, cheque o saldo.");
        }
        return m;
    }

    /**
     * El turno del que sale el dinero: el que se eligió o el que tiene abierto
     * quien la emite. El efectivo lo exige —si no, la gaveta amanece con menos
     * y nadie sabe por qué—; los demás medios no tocan la gaveta.
     */
    private CashRegister turno(@Nullable Long id, @Nullable User user, String medio, Long companyId) {
        CashRegister r;
        if (id != null) {
            r = registers.findByIdAndCompanyId(id, companyId)
                    .orElseThrow(() -> new ResourceNotFoundException("Turno de caja " + id + " no encontrado"));
            if (!"open".equals(r.getStatus())) {
                throw new IllegalStateException("Ese turno de caja ya está cerrado; elige uno abierto.");
            }
        } else {
            r = user == null ? null
                    : registers.findByCompanyIdAndUserIdAndStatus(companyId, user.getId(), "open").orElse(null);
        }
        boolean deOtroDia = r != null && r.getBusinessDate() != null && !LocalDate.now().equals(r.getBusinessDate());
        if (SalePaymentRules.EFECTIVO.equals(medio)) {
            if (r == null) {
                throw new IllegalStateException("Para devolver efectivo hace falta un turno de caja abierto: "
                        + "abre una caja o elige de cuál sale el dinero.");
            }
            if (deOtroDia) {
                throw new IllegalStateException("El turno abierto es del " + r.getBusinessDate()
                        + ". Ciérralo con el arqueo de ese día antes de devolver efectivo hoy.");
            }
        }
        return deOtroDia ? null : r;
    }

    private Sale documento(Sale venta, CreditNoteRules.Nota nota, String tipo, String motivo, String medio,
                           @Nullable CashRegister turno, @Nullable User user, Long companyId) {
        boolean aSaldo = SALDO.equals(medio);
        Sale d = new Sale();
        d.setCompanyId(companyId);
        d.setDocType("NCRE");
        d.setSeries("A");
        d.setDocNumber(sequences.next("NCRE", "A"));
        d.setRelatedSaleId(venta.getId());
        d.setReason(motivo.length() > 200 ? motivo.substring(0, 200) : motivo);
        d.setClient(venta.getClient());
        d.setBranch(venta.getBranch());
        d.setProjectId(venta.getProjectId());
        d.setOrigin(venta.getOrigin());
        d.setUser(user);
        d.setCashRegister(turno);
        d.setSaleDate(Instant.now());
        d.setCredit(aSaldo);
        // Igual que una venta al crédito, para que los reportes por medio de pago las junten.
        d.setPaymentMethod(aSaldo ? "credito" : medio);
        d.setStatus("paid");

        if (CreditNoteRules.DESCUENTO.equals(tipo)) {
            SaleItem i = new SaleItem();
            i.setConcept("Descuento sobre " + venta.visibleNumber());
            i.setQuantity(BigDecimal.ONE);
            i.setUnitPrice(nota.total());
            i.setLineTotal(nota.total());
            d.addItem(i);
        } else {
            Map<Long, SaleItem> originales = new HashMap<>();
            venta.getItems().forEach(i -> originales.put(i.getId(), i));
            for (CreditNoteRules.Renglon r : nota.renglones()) {
                SaleItem o = originales.get(r.itemId());
                SaleItem i = new SaleItem();
                i.setRelatedItemId(o.getId());
                i.setProduct(o.getProduct());
                i.setConcept(o.getConcept());
                if (o.getProduct() != null) i.nameAs(o.description(), o.code());
                i.setQuantity(r.cantidad());
                i.setSaleUnitId(o.getSaleUnitId());
                i.setUnitName(o.getUnitName());
                i.setUnitFactor(o.getUnitFactor());
                i.setStockQuantity(o.getProduct() == null ? null : r.existencia());
                i.setUnitPrice(o.getUnitPrice());
                // El precio de lista y lo que se rebajó: el documento se lee igual que la factura.
                BigDecimal rebaja = o.getUnitPrice().multiply(r.cantidad()).setScale(2, RoundingMode.HALF_UP)
                        .subtract(r.importe()).max(BigDecimal.ZERO);
                i.setDiscount(rebaja);
                i.setDiscountSource(rebaja.signum() == 0 ? "none"
                        : "none".equals(o.getDiscountSource()) ? "manual" : o.getDiscountSource());
                i.setLineTotal(r.importe());
                d.addItem(i);
            }
        }
        d.setDiscountTotal(nota.ajuste());
        d.setTaxRate(venta.getTaxRate());
        d.setTotal(nota.total());
        d.setTax(nota.iva());
        d.setSubtotal(nota.total().subtract(nota.iva()));
        d.setInvoiceLookId(looks.paraEmitir(d));
        return d;
    }

    private void contabilizar(Sale doc, Sale venta, CreditNoteRules.Nota nota, String medio, boolean aSaldo) {
        Map<String, BigDecimal> montos = new HashMap<>(Map.of("total", nota.total(),
                "base", nota.total().subtract(nota.iva()), "iva", nota.iva()));
        if (!aSaldo) montos.putAll(SalePaymentRules.porMedio(medio, nota.total()));
        posting.postCase(aSaldo ? PostingCase.POS_NOTA_CREDITO_CREDITO : PostingCase.POS_NOTA_CREDITO_CONTADO,
                "sale", doc.getId(), LocalDate.now(),
                "Nota de crédito " + doc.getDocNumber() + " · " + venta.getDocNumber(), doc.getDocNumber(),
                venta.getClient() != null ? venta.getClient().getName() : null, montos, null, centroDeCosto(venta));
    }

    /** El centro de costo del proyecto de la venta, si tiene. */
    private Long centroDeCosto(Sale venta) {
        return venta.getProjectId() == null ? null
                : projects.findById(venta.getProjectId()).map(Project::getCostCenterId).orElse(null);
    }

    private static CreditNoteDtos.Response toResponse(CreditNote n) {
        var items = n.getItems().stream().map(i -> new CreditNoteDtos.ItemResponse(
                i.getId(), i.getProduct() != null ? i.getProduct().getId() : null,
                i.getItemName() != null || i.getProduct() == null ? i.getItemName() : i.getProduct().getName(),
                i.getQuantity(), i.getUnitPrice(), i.getLineTotal(), i.getUnitName())).toList();
        Sale d = n.getDocument();
        return new CreditNoteDtos.Response(n.getId(), d != null ? d.visibleNumber() : n.getDocNumber(), n.getNoteType(),
                n.getSale() != null ? n.getSale().visibleNumber() : n.getTicketRef(),
                n.getSale() != null ? n.getSale().getId() : null,
                n.getClient() != null ? n.getClient().getId() : null,
                n.getClientName(), n.getClientNit(), n.getCashier(), n.getBranchName(),
                n.getReturnDate(), n.getReason(), n.getRefundMethod(), n.getTotal(), n.getStatus(),
                n.getFelStatus(), n.getFelUuid(), n.getFelError(), items,
                d != null ? d.getId() : null, d != null ? d.getTax() : null, d != null ? d.getDiscountTotal() : null);
    }
}
