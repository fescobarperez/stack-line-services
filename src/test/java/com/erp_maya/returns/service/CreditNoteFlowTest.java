package com.erp_maya.returns.service;

import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.catalog.domain.Product;
import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.service.FelService;
import com.erp_maya.inventory.domain.StockMovement;
import com.erp_maya.inventory.service.InventoryPostingService;
import com.erp_maya.inventory.service.StockService;
import com.erp_maya.invoice.service.InvoiceLooks;
import com.erp_maya.loyalty.service.SaleLoyaltyService;
import com.erp_maya.marketing.repository.PromotionUsageRepository;
import com.erp_maya.bank.service.SaleBankService;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import com.erp_maya.pos.repository.CashRegisterRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.pos.service.SaleVoidService;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.receivable.repository.PaymentRepository;
import com.erp_maya.receivable.service.ClientAdvanceService;
import com.erp_maya.returns.domain.CreditNote;
import com.erp_maya.returns.dto.CreditNoteDtos;
import com.erp_maya.returns.repository.CreditNoteRepository;
import com.erp_maya.salud.service.SaludInvoiceService;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.sequence.service.DocumentSequenceService;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Que emitir y anular una nota mueva documento, partida, bodega, caja y saldo, y lo deje todo como estaba. */
class CreditNoteFlowTest {

    private static final long EMPRESA = 7L;
    private static final long CAJERO = 15L;
    /** Ninguna de estas ventas es de un miembro: los puntos se prueban en SaleLoyaltyServiceTest. */
    private static final SaleLoyaltyService SIN_PUNTOS = new SaleLoyaltyService(null, null, null, null, null);
    /** Con qué diseño sale cada nota se prueba en DisenoDeCadaFacturaDbTest. */
    private static final InvoiceLooks SIN_DISENO = new InvoiceLooks(null, null, null, null, null, null, null) {
        @Override public Long paraEmitir(Sale documento) { return null; }
    };

    private record Partida(PostingCase caso, Map<String, BigDecimal> montos) {}

    private long ids = 100;
    private final Map<Long, Sale> ventas = new HashMap<>();
    private final List<CreditNote> notas = new ArrayList<>();
    private final Map<Long, BigDecimal> pagado = new HashMap<>();
    private final List<Partida> partidas = new ArrayList<>();
    private final List<String> bodega = new ArrayList<>();
    private CashRegister turno = turno(LocalDate.now());

    // ── Emitir ───────────────────────────────────────────────────────────

    @Test
    void devolverEnEfectivoSaleDeLaCajaYBajaElIngresoYElIva() {
        Sale venta = venta("FAC-1", false, "efectivo", "2", "672");
        var r = servicio().create(pide(venta, "devolucion", null, "1"), CAJERO);

        Sale doc = ventas.get(r.documentId());
        assertEquals("NCRE", doc.getDocType());
        assertEquals(venta.getId(), doc.getRelatedSaleId());
        assertEquals("NCR-000001", r.docNumber());
        igual("336", r.total());
        igual("36", r.tax());
        assertEquals("efectivo", r.refundMethod());
        assertEquals("Cajero", r.cashier());
        assertEquals("uuid-" + doc.getId(), r.felUuid());

        igual("336", turno.getRefunds());
        igual("1000", turno.getSalesCash());
        igual("1000", turno.getSalesTotal());
        assertEquals(List.of("return 1 NCR-000001"), bodega);

        Partida p = partidas.get(0);
        assertEquals(PostingCase.POS_NOTA_CREDITO_CONTADO, p.caso());
        igual("336", p.montos().get("total"));
        igual("300", p.montos().get("base"));
        igual("36", p.montos().get("iva"));
        igual("336", p.montos().get("efectivo"));
    }

    @Test
    void laDeUnaVentaAlCreditoBajaLoQueDebeElClienteYNoTocaLaCaja() {
        Sale venta = venta("FAC-2", true, "credito", "4", "1344");
        var r = servicio().create(pide(venta, "devolucion", null, "1"), CAJERO);
        Sale doc = ventas.get(r.documentId());
        assertTrue(doc.isCredit());
        assertNull(doc.getCashRegister());
        assertEquals("saldo", r.refundMethod());
        igual("0", turno.getRefunds());
        assertEquals(PostingCase.POS_NOTA_CREDITO_CREDITO, partidas.get(0).caso());
        assertNull(partidas.get(0).montos().get("efectivo"));
    }

    @Test
    void deUnaVentaAlCreditoSoloSeDevuelveEnDineroLoYaPagado() {
        Sale venta = venta("FAC-3", true, "credito", "4", "400");
        pagado.put(venta.getId(), n("150"));
        String e = falla(() -> servicio().create(pide(venta, "devolucion", "efectivo", "2"), CAJERO));
        assertTrue(e.contains("150.00"), e);
        servicio().create(pide(venta, "devolucion", "efectivo", "1"), CAJERO);
        igual("50", servicio().returnable(venta.getId(), CAJERO).moneyLimit());
        falla(() -> servicio().create(pide(venta, "devolucion", "efectivo", "1"), CAJERO));
    }

    @Test
    void laSegundaNotaSoloAlcanzaParaLoQueQueda() {
        Sale venta = venta("FAC-4", false, "efectivo", "2", "672");
        servicio().create(pide(venta, "devolucion", null, "1"), CAJERO);
        falla(() -> servicio().create(pide(venta, "devolucion", null, "2"), CAJERO));

        var q = servicio().returnable(venta.getId(), CAJERO);
        igual("336", q.remaining());
        igual("1", q.lines().get(0).available());
        igual("336", servicio().create(pide(venta, "anulacion", null), CAJERO).total());
        falla(() -> servicio().create(pide(venta, "anulacion", null), CAJERO));
    }

    @Test
    void elDescuentoNoRegresaNadaABodega() {
        Sale venta = venta("FAC-5", false, "tarjeta", "1", "1120");
        var r = servicio().create(new CreditNoteDtos.Request(venta.getId(), "descuento", "Rayón en la tapa", null, null,
                null, n("112")), CAJERO);
        assertTrue(bodega.isEmpty());
        assertEquals("tarjeta", r.refundMethod());
        // Por tarjeta no sale nada de la gaveta: baja lo vendido con tarjeta.
        igual("0", turno.getRefunds());
        igual("888", turno.getSalesTotal());
        igual("-112", turno.getSalesCard());
        // Y luego se devuelve el artículo: solo queda por acreditar el resto.
        igual("1008", servicio().create(pide(venta, "devolucion", "tarjeta", "1"), CAJERO).total());
    }

    @Test
    void elEfectivoExigeUnTurnoAbiertoDeHoy() {
        Sale venta = venta("FAC-6", false, "efectivo", "1", "112");
        turno = null;
        assertTrue(falla(() -> servicio().create(pide(venta, "anulacion", null), CAJERO)).contains("turno de caja abierto"));
        turno = turno(LocalDate.now().minusDays(1));
        assertTrue(falla(() -> servicio().create(pide(venta, "anulacion", null), CAJERO)).contains("arqueo"));
        // Por transferencia sí: no toca la gaveta, ni el turno de ayer.
        servicio().create(pide(venta, "anulacion", "transferencia"), CAJERO);
        igual("1000", turno.getSalesTotal());
    }

    @Test
    void loQueNoSePuedeAcreditarSeRechaza() {
        Sale anulada = venta("FAC-7", false, "efectivo", "1", "112");
        anulada.setStatus("cancelled");
        falla(() -> servicio().create(pide(anulada, "anulacion", null), CAJERO));

        Sale nota = venta("NCR-9", false, "efectivo", "1", "112");
        nota.setDocType("NCRE");
        assertTrue(falla(() -> servicio().create(pide(nota, "anulacion", null), CAJERO)).contains("anúlala"));

        Sale sinCliente = venta("FAC-8", false, "efectivo", "1", "112");
        sinCliente.setClient(null);
        assertTrue(falla(() -> servicio().create(pide(sinCliente, "anulacion", "saldo"), CAJERO)).contains("no tiene cliente"));
        falla(() -> servicio().create(pide(sinCliente, "anulacion", "trueque"), CAJERO));
        falla(() -> servicio().create(new CreditNoteDtos.Request(sinCliente.getId(), "anulacion", "  x ", null, null, null, null), CAJERO));
        assertTrue(partidas.isEmpty() && notas.isEmpty());
    }

    // ── Anular la nota ───────────────────────────────────────────────────

    @Test
    void anularLaNotaDejaTodoComoEstaba() {
        Sale venta = venta("FAC-10", false, "efectivo", "2", "672");
        var r = servicio().create(pide(venta, "devolucion", null, "1"), CAJERO);
        bodega.clear();
        String e = falla(() -> anulador().anular(venta.getId(), "se arrepintió", CAJERO));
        assertTrue(e.contains("notas de crédito"), e);

        anulador().anular(r.documentId(), "se emitió por error", CAJERO);
        igual("0", turno.getRefunds());
        igual("1000", turno.getSalesTotal());
        igual("1000", turno.getSalesCash());
        assertEquals(List.of("undo credit_note NCR-000001", "undo sale NCR-000001"), bodega);
        Partida p = partidas.get(1);
        assertEquals(PostingCase.POS_NOTA_CREDITO_CONTADO, p.caso());
        igual("-336", p.montos().get("total"));
        igual("-300", p.montos().get("base"));
        igual("-36", p.montos().get("iva"));
        igual("-336", p.montos().get("efectivo"));
        assertEquals("cancelled", notas.get(0).getStatus());
        assertEquals("cancelled", ventas.get(r.documentId()).getStatus());
        igual("672", servicio().returnable(venta.getId(), CAJERO).remaining());
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private CreditNoteDtos.Request pide(Sale venta, String tipo, String medio, String... cantidades) {
        List<CreditNoteDtos.ItemRequest> items = new ArrayList<>();
        for (int i = 0; i < cantidades.length; i++) {
            items.add(new CreditNoteDtos.ItemRequest(venta.getItems().get(i).getId(), n(cantidades[i])));
        }
        return new CreditNoteDtos.Request(venta.getId(), tipo, "Llegó golpeada", medio, null, items, null);
    }

    private Sale venta(String doc, boolean credito, String medio, String cantidad, String total) {
        Client c = new Client();
        c.setId(29L);
        c.setName("Hotel Las Flores");
        Branch b = new Branch();
        b.setId(1L);
        b.setName("Central");
        Sale s = new Sale();
        s.setId(++ids);
        s.setCompanyId(EMPRESA);
        s.setDocNumber(doc);
        s.setClient(c);
        s.setBranch(b);
        s.setCredit(credito);
        s.setPaymentMethod(medio);
        s.setTotal(n(total));
        s.setSaleDate(Instant.now());
        Product p = new Product();
        p.setId(96L);
        p.setName("Silla");
        SaleItem i = new SaleItem();
        i.setId(++ids);
        i.setProduct(p);
        i.setQuantity(n(cantidad));
        i.setUnitPrice(n(total).divide(n(cantidad)));
        i.setLineTotal(n(total));
        s.addItem(i);
        ventas.put(s.getId(), s);
        return s;
    }

    private static CashRegister turno(LocalDate dia) {
        CashRegister r = new CashRegister();
        r.setId(5L);
        r.setCompanyId(EMPRESA);
        r.setStatus("open");
        r.setBusinessDate(dia);
        r.setOpeningAmount(n("500"));
        r.setSalesTotal(n("1000"));
        r.setSalesCash(n("1000"));
        return r;
    }

    private static final TenantContext EMPRESA_ACTUAL = new TenantContext() {
        @Override public Long getCompanyId() { return EMPRESA; }
    };

    private SaleRepository repoVentas() {
        return repo(SaleRepository.class, Map.of(
                "findByIdAndCompanyId", a -> Optional.ofNullable(ventas.get((Long) a[0])),
                "lockFor", a -> Optional.of(a[1]),
                "findByCompanyIdAndRelatedSaleIdAndStatusNot", a -> vigentesDe((Long) a[1]),
                "existsByCompanyIdAndRelatedSaleIdAndStatusNot", a -> !vigentesDe((Long) a[1]).isEmpty(),
                "save", a -> {
                    Sale s = (Sale) a[0];
                    s.setId(++ids);
                    s.getItems().forEach(i -> i.setId(++ids));
                    ventas.put(s.getId(), s);
                    return s;
                },
                "flush", a -> null,
                "update", a -> a[0]));
    }

    private List<Sale> vigentesDe(Long id) {
        return ventas.values().stream().filter(s -> id.equals(s.getRelatedSaleId()) && !"cancelled".equals(s.getStatus())).toList();
    }

    private CreditNoteRepository repoNotas() {
        return repo(CreditNoteRepository.class, Map.of(
                "findByCompanyIdAndSaleId", a -> notas.stream().filter(x -> x.getSale().getId().equals(a[1])).toList(),
                "findByCompanyIdAndDocumentId", a -> notas.stream().filter(x -> x.getDocument().getId().equals(a[1])).findFirst(),
                "save", a -> { notas.add((CreditNote) a[0]); return a[0]; },
                "update", a -> a[0]));
    }

    private CashRegisterRepository repoCajas() {
        return repo(CashRegisterRepository.class, Map.of(
                "findByCompanyIdAndUserIdAndStatus", a -> Optional.ofNullable(turno),
                "findByCompanyIdAndStatus", a -> List.of(),
                "update", a -> a[0]));
    }

    private UserRepository repoUsuarios() {
        User u = new User();
        u.setId(CAJERO);
        u.setName("Cajero");
        return repo(UserRepository.class, Map.of("findByIdAndCompanyId", a -> Optional.of(u)));
    }

    private final PostingService contabilidad = new PostingService(null, null, null, null, null, null) {
        @Override
        public JournalEntry postCase(PostingCase caso, String tipo, Long id, LocalDate dia, String desc, String ref,
                                     String tercero, Map<String, BigDecimal> montos, Long cuenta, Long centro) {
            partidas.add(new Partida(caso, montos));
            return null;
        }
    };

    private final StockService existencias = new StockService(null, null, null, null, null, null, null, null, null, null, null) {
        @Override
        public List<StockMovement> returnToOrigin(Product p, Branch b, User u, String tipo, BigDecimal q, String refTipo,
                                                  String ref, Origin origen) {
            bodega.add(tipo + " " + q.stripTrailingZeros().toPlainString() + " " + ref);
            return List.of();
        }

        @Override
        public void lock(java.util.Collection<Long> productos) {}

        @Override
        public List<StockMovement> undo(String refTipo, String ref, String tipo, User u) {
            bodega.add("undo " + refTipo + " " + ref);
            return List.of();
        }
    };

    private final FelService certificador = new FelService(null, null, null, null, null, null, null, null) {
        @Override
        public FelDtos.Response certify(FelDtos.CertifyRequest r) {
            assertEquals("NCRE", r.dteType());
            return new FelDtos.Response(1L, r.saleId(), r.dteType(), r.series(), "1", "uuid-" + r.saleId(), "A", null, null,
                    null, null, null, null, "autorizado", null, null, null, null, false, "simulado", null, 0);
        }

        @Override public String modoDeNota(Long ventaId, String tipo) { return "simulado"; }
        @Override public void prepararAnulacion(Sale s) {}
        @Override public void anularDeVenta(Sale s, String motivo) {}
    };

    /** Lo que la nota y su anulación le avisan a los bancos, a los anticipos y a Salud; cada uno tiene su prueba. */
    private final List<String> avisos = new ArrayList<>();
    private final SaleBankService bancos = new SaleBankService(null, null, null, null, null, null) {
        @Override public void registrar(Sale d, Map<String, BigDecimal> medios) {
            medios.forEach((m, v) -> { if (v.signum() != 0) avisos.add("banco " + m + " " + v.stripTrailingZeros().toPlainString()); });
        }
        @Override public void deshacer(Sale d) { avisos.add("banco deshace " + d.getDocNumber()); }
    };
    private final ClientAdvanceService anticipos = new ClientAdvanceService(null, null, null, null, null, null) {
        @Override public BigDecimal aplicadoA(Long venta) { return adelantado.getOrDefault(venta, BigDecimal.ZERO); }
        @Override public void liberar(Sale s) { avisos.add("anticipo libera " + s.getDocNumber()); }
    };
    private final SaludInvoiceService salud = new SaludInvoiceService(null, null, null, null, null) {
        @Override public void facturaAcreditada(Sale v, Sale nota, boolean completa, Long quien) { avisos.add("salud " + (completa ? "completa" : "parcial")); }
        @Override public void facturaAnulada(Sale v, String motivo, Long quien) { avisos.add("salud anula " + v.getDocNumber()); }
        @Override public void notaAnulada(Sale nota, Long quien) { avisos.add("salud anula nota " + nota.getDocNumber()); }
    };
    private final Map<Long, BigDecimal> adelantado = new HashMap<>();

    @Test
    void laNotaYSuAnulacionLleganAlBancoALosAnticiposYASalud() {
        Sale venta = venta("FAC-80", false, "tarjeta", "2", "672");
        var r = servicio().create(pide(venta, "devolucion", null, "1"), CAJERO);
        servicio().create(pide(venta, "anulacion", "efectivo"), CAJERO);
        anulador().anular(r.documentId(), "se emitió por error", CAJERO);
        assertEquals(List.of("banco tarjeta -336", "salud parcial", "banco efectivo -336", "salud completa",
                "salud anula nota NCR-000001", "banco deshace NCR-000001", "anticipo libera NCR-000001"), avisos);
    }

    @Test
    void loPagadoConAnticipoTambienSePuedeDevolverEnDinero() {
        Sale venta = venta("FAC-81", true, "credito", "4", "400");
        adelantado.put(venta.getId(), n("150"));
        igual("150", servicio().returnable(venta.getId(), CAJERO).moneyLimit());
    }

    private CreditNoteService servicio() {
        return new CreditNoteService(repoNotas(), repoVentas(),
                repo(PaymentRepository.class, Map.of("paidForSale", a -> pagado.getOrDefault((Long) a[1], BigDecimal.ZERO))),
                repoCajas(), repoUsuarios(), repo(ProjectRepositories.Projects.class, Map.of()), existencias,
                new InventoryPostingService(contabilidad),
                new DocumentSequenceService(null, null, null) {
                    @Override public String next(String tipo, String serie) { return String.format("NCR-%06d", notas.size() + 1); }
                }, contabilidad, certificador, SIN_PUNTOS, bancos, anticipos, salud, SIN_DISENO, EMPRESA_ACTUAL);
    }

    private SaleVoidService anulador() {
        ventas.values().stream().filter(s -> "NCRE".equals(s.getDocType())).forEach(s -> s.setCashRegister(turno));
        return new SaleVoidService(repoVentas(), repo(PaymentRepository.class, Map.of("existsBySaleIdAndCompanyId", a -> false)),
                repo(PromotionUsageRepository.class, Map.of("deleteByCompanyIdAndSaleId", a -> 0L)), repoCajas(), repoUsuarios(),
                existencias, new InventoryPostingService(contabilidad), repo(JournalEntryRepository.class, Map.of("findByCompanyIdAndSourceTypeAndSourceId", a -> {
                    JournalEntry e = new JournalEntry();
                    e.setStatus("posted");
                    return List.of(e);
                })), contabilidad, certificador,
                repo(CompanySettingRepository.class, Map.of("findByCompanyIdAndSettingKey", a -> Optional.empty())),
                repoNotas(), SIN_PUNTOS, bancos, anticipos, salud, EMPRESA_ACTUAL);
    }

    @SuppressWarnings("unchecked")
    private static <T> T repo(Class<T> tipo, Map<String, Function<Object[], Object>> metodos) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (proxy, m, args) -> {
            Function<Object[], Object> f = metodos.get(m.getName());
            if (f == null) throw new AssertionError("No se esperaba " + tipo.getSimpleName() + "." + m.getName());
            Object r = f.apply(args);
            return m.getReturnType() == void.class ? null : r;
        });
    }

    private static String falla(org.junit.jupiter.api.function.Executable e) {
        return assertThrows(IllegalStateException.class, e).getMessage();
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, n(esperado).compareTo(real), "esperaba " + esperado + " y dio " + real);
    }
}
