package com.erp_maya.pos.service;

import com.erp_maya.salud.service.SaludInvoiceService;
import com.erp_maya.receivable.service.ClientAdvanceService;
import com.erp_maya.bank.service.SaleBankService;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.service.FelService;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.service.InventoryPostingService;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.loyalty.service.SaleLoyaltyService;
import com.erp_maya.marketing.repository.PromotionUsageRepository;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.repository.CashRegisterRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import com.erp_maya.returns.domain.CreditNote;
import com.erp_maya.returns.repository.CreditNoteRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Anula una venta de punta a punta. Deshace todo lo que hizo al registrarse:
 *
 *   - DTE: lo anula ante la SAT, al final: si el certificador no lo acepta, no se anula nada.
 *   - Contabilidad: la partida de la venta se conserva (es un hecho) y se
 *     registra su contrapartida con la plantilla asociada a la anulación
 *     (pos.anulacion.contado / .credito, en Contabilidad → Partidas
 *     automáticas). Sin plantilla asociada, la anulación se bloquea.
 *   - Inventario: devuelve a bodega lo vendido, con su movimiento en el kardex.
 *   - Caja: si el turno sigue abierto, saca la venta de sus totales.
 *   - Promociones: sus usos dejan de contar.
 *   - Puntos: se quitan los que dio y vuelven los que se canjearon.
 *
 * Y queda en estado 'cancelled', el que ya excluyen el saldo de clientes, la
 * antigüedad de CxC, lo facturado de proyectos, el tablero y los reportes.
 *
 * Sirve igual para una nota de crédito: lo devuelto vuelve a salir de bodega,
 * el dinero vuelve a contar en el turno y su partida se revierte.
 *
 * Se niega a anular lo que no se puede deshacer limpio: una venta con abonos
 * (el dinero ya entró contra ella), una con notas de crédito vigentes, o una
 * fuera del plazo que la empresa configure (fel.annul_max_hours).
 */
@Singleton
public class SaleVoidService {

    private final SaleRepository sales;
    private final PaymentRepository payments;
    private final PromotionUsageRepository promotionUsage;
    private final CashRegisterRepository registers;
    private final UserRepository users;
    private final StockService stock;
    private final InventoryPostingService accounting;
    private final JournalEntryRepository entries;
    private final PostingService posting;
    private final FelService fel;
    private final CompanySettingRepository settings;
    private final CreditNoteRepository notes;
    private final SaleLoyaltyService loyalty;
    private final SaleBankService banks;
    private final ClientAdvanceService advances;
    private final SaludInvoiceService salud;
    private final TenantContext tenant;

    public SaleVoidService(SaleRepository sales, PaymentRepository payments, PromotionUsageRepository promotionUsage,
                           CashRegisterRepository registers, UserRepository users, StockService stock,
                           InventoryPostingService accounting,
                           JournalEntryRepository entries, PostingService posting, FelService fel,
                           CompanySettingRepository settings, CreditNoteRepository notes,
                           SaleLoyaltyService loyalty, SaleBankService banks, ClientAdvanceService advances,
                           SaludInvoiceService salud, TenantContext tenant) {
        this.banks = banks;
        this.advances = advances;
        this.salud = salud;
        this.loyalty = loyalty;
        this.sales = sales;
        this.payments = payments;
        this.promotionUsage = promotionUsage;
        this.registers = registers;
        this.users = users;
        this.stock = stock;
        this.accounting = accounting;
        this.entries = entries;
        this.posting = posting;
        this.fel = fel;
        this.settings = settings;
        this.notes = notes;
        this.tenant = tenant;
    }

    @Transactional
    public SaleDtos.Response anular(Long saleId, String motivo, Long userId) {
        Long companyId = tenant.getCompanyId();
        Sale s = sales.findByIdAndCompanyId(saleId, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Venta " + saleId + " no encontrada"));
        String doc = s.getDocNumber() != null ? s.getDocNumber() : "#" + s.getId();
        String visible = s.visibleNumber() != null ? s.visibleNumber() : doc;
        String razon = motivo == null ? "" : motivo.trim();

        if ("cancelled".equalsIgnoreCase(s.getStatus())) {
            throw new IllegalStateException("El documento " + visible + " ya está anulado.");
        }
        if (razon.length() < 5) {
            throw new IllegalStateException("Escribe el motivo de la anulación (al menos 5 caracteres).");
        }
        Integer plazo = plazoHoras(companyId);
        if (plazo != null && s.getSaleDate() != null
                && Instant.now().isAfter(s.getSaleDate().plus(plazo, ChronoUnit.HOURS))) {
            throw new IllegalStateException("La venta " + visible + " tiene más de " + plazo
                    + " horas: venció el plazo de anulación configurado (Configuración → FEL).");
        }
        if (payments.existsBySaleIdAndCompanyId(s.getId(), companyId)) {
            throw new IllegalStateException("La venta " + visible + " tiene cobros registrados; "
                    + "no se puede anular mientras tenga abonos aplicados.");
        }
        if (sales.existsByCompanyIdAndRelatedSaleIdAndStatusNot(companyId, s.getId(), "cancelled")) {
            throw new IllegalStateException("La venta " + visible + " tiene notas de crédito o débito vigentes; anúlalas primero.");
        }

        User user = userId == null ? null : users.findByIdAndCompanyId(userId, companyId).orElse(null);

        fel.prepararAnulacion(s);

        // Lo que esta factura le dio a un paciente: su anticipo, su paquete o sus citas
        // cobradas. Va primero porque puede impedir la anulación.
        if (SaleService.resta(s)) salud.notaAnulada(s, userId);
        else salud.facturaAnulada(s, razon, userId);

        // Una nota de crédito se deshace al revés: lo devuelto vuelve a salir de
        // bodega y el dinero vuelve a contar en el turno.
        boolean esNota = SaleService.resta(s);
        CreditNote nota = esNota ? notes.findByCompanyIdAndDocumentId(companyId, s.getId()).orElse(null) : null;
        List<StockMovement> movidos = new ArrayList<>();
        if (esNota) {
            movidos.addAll(stock.undo("credit_note", doc, "return_void", user));
            movidos.addAll(stock.undo("sale", doc, "return_void", user));   // notas emitidas antes de la 118
        }

        // Inventario: el movimiento inverso del que hizo la venta (que restó la cantidad).
        if (!esNota) {
            // Por producto y no por renglón: el segundo del mismo producto regresaría a los
            // lotes que ya llenó el primero.
            Map<Product, BigDecimal> vendido = s.stockByProduct();
            stock.lock(vendido.keySet().stream().map(Product::getId).toList());
            // Regresa a los lotes de los que salió la venta (sin lotes, como siempre).
            vendido.forEach((producto, cantidad) -> movidos.addAll(stock.returnToOrigin(producto, s.getBranch(), user,
                    "sale_void", cantidad, "sale", doc, new StockService.Origin(s.getBranch(), "sale", List.of(doc)))));
        }

        // Caja: solo si el turno sigue abierto. Uno cerrado ya se arqueó y sus
        // totales son historia; el dinero que se devuelva hoy sale del turno de hoy.
        CashRegister r = s.getCashRegister();
        if (r != null && "open".equals(r.getStatus())) {
            BigDecimal total = s.getTotal() != null ? s.getTotal() : BigDecimal.ZERO;
            if (s.isCredit()) {
                // De ahí no entró dinero: solo cambia el dato de lo vendido al crédito.
                if (!esNota) r.setSalesCredit(r.getSalesCredit().subtract(total));
            } else if (nota != null) {
                ShiftTotals.devolver(r, s.getPaymentMethod(), total.negate());
            } else {
                r.setSalesTotal(r.getSalesTotal().subtract(total));
                // Cada pago sale de su medio (pago dividido, 103).
                Map<String, BigDecimal> medios = SaleService.medios(s, total);
                r.setSalesCash(r.getSalesCash().subtract(medios.get(SalePaymentRules.EFECTIVO)));
                r.setSalesCard(r.getSalesCard().subtract(medios.get(SalePaymentRules.TARJETA)));
            }
            registers.update(r);
        }

        // Contabilidad: la partida de la venta queda como está y la anulación
        // registra su contrapartida, con los mismos montos y centro de costo. La
        // de una nota de crédito es su misma plantilla con los montos en negativo:
        // así revierte las cuentas que la empresa le haya puesto.
        JournalEntry original = entries.findByCompanyIdAndSourceTypeAndSourceId(companyId, "sale", s.getId()).stream()
                .filter(e -> e.getReversesEntryId() == null && !"void".equalsIgnoreCase(e.getStatus()))
                .findFirst().orElse(null);
        Long centro = original == null ? null : original.getLines().stream()
                .map(l -> l.getCostCenterId()).filter(c -> c != null).findFirst().orElse(null);
        String cliente = s.getClient() != null ? s.getClient().getName() : null;
        if (original != null) {
            BigDecimal total = SaleService.signedOf(s);
            BigDecimal iva = s.getTax() != null ? s.getTax() : BigDecimal.ZERO;
            if (total.signum() < 0) iva = iva.negate();
            String desc = "Anulación " + doc + ": " + (razon.length() > 120 ? razon.substring(0, 120) : razon);
            PostingCase caso = esNota
                    ? (s.isCredit() ? PostingCase.POS_NOTA_CREDITO_CREDITO : PostingCase.POS_NOTA_CREDITO_CONTADO)
                    : (s.isCredit() ? PostingCase.POS_ANULACION_CREDITO : PostingCase.POS_ANULACION_CONTADO);
            posting.postCase(caso,
                    "sale_void", s.getId(), LocalDate.now(), desc, doc, cliente,
                    montosAnulacion(s, total, iva), null, centro);
        }
        // Y el costo de lo que volvió a la bodega (o volvió a salir, si era una nota),
        // al mismo costo con que se movió. Si la venta es anterior a la 125 no lo tiene.
        accounting.costOfSale(InventoryPostingService.SALE_VOID, s.getId(), "Costo de la anulación " + doc, doc, cliente,
                movidos, centro);

        // Lo que entró o salió del banco, y el anticipo que la factura había usado.
        banks.deshacer(s);
        advances.liberar(s);

        promotionUsage.deleteByCompanyIdAndSaleId(companyId, s.getId());
        loyalty.anular(s);
        if (nota != null) {
            nota.setStatus("cancelled");   // para que Devoluciones la muestre anulada
            notes.update(nota);
        }

        s.setStatus("cancelled");
        s.setVoidedAt(Instant.now());
        s.setVoidReason(razon);
        s.setVoidedBy(user != null ? user.getId() : null);
        SaleDtos.Response anulada = SaleService.toResponse(sales.update(s));
        // Que la base ya haya aceptado todo lo demás: lo que la SAT anula no se puede deshacer.
        sales.flush();
        fel.anularDeVenta(s, razon);
        return anulada;
    }

    /** Plazo de anulación en horas (fel.annul_max_hours); sin configurar, no hay plazo. */
    private Integer plazoHoras(Long companyId) {
        return settings.findByCompanyIdAndSettingKey(companyId, "fel.annul_max_hours")
                .map(x -> x.getSettingValue())
                .filter(v -> v != null && v.trim().matches("\\d+"))
                .map(v -> Integer.valueOf(v.trim()))
                .filter(h -> h > 0)
                .orElse(null);
    }

    /** Los montos de la contrapartida; de contado, también por medio de pago (103). */
    private static Map<String, BigDecimal> montosAnulacion(com.erp_maya.pos.domain.Sale s, BigDecimal total, BigDecimal iva) {
        Map<String, BigDecimal> m = new java.util.HashMap<>(Map.of("total", total, "base", total.subtract(iva), "iva", iva));
        if (!s.isCredit()) m.putAll(SaleService.medios(s, total));
        return m;
    }
}
