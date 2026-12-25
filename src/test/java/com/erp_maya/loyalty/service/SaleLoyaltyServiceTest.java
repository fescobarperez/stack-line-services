package com.erp_maya.loyalty.service;

import com.erp_maya.loyalty.domain.LoyaltyAccount;
import com.erp_maya.loyalty.domain.LoyaltyMovement;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Program;
import com.erp_maya.loyalty.repository.LoyaltyAccountRepository;
import com.erp_maya.loyalty.repository.LoyaltyMovementRepository;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.repository.SaleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Que vender, devolver y anular muevan los puntos y los dejen como estaban al deshacer. */
class SaleLoyaltyServiceTest {

    private static final long EMPRESA = 7L;

    private final LoyaltyAccount cuenta = new LoyaltyAccount();
    private final Client ana = new Client();
    private final List<LoyaltyMovement> movimientos = new ArrayList<>();
    private final List<Sale> notas = new ArrayList<>();
    private Program programa = LoyaltyProgramService.POR_DEFECTO;
    private List<String> modulos = List.of("commercial");
    private long ids = 100;

    @BeforeEach
    void miembro() {
        ana.setId(29L);
        ana.setName("Ana");
        cuenta.setId(3L);
        cuenta.setCompanyId(EMPRESA);
        cuenta.setClient(ana);
        cuenta.setPointsBalance(200);
        cuenta.setPointsEarned(480);
        cuenta.setPointsRedeemed(280);
        cuenta.setTotalSpent(n("4800"));
    }

    @Test
    void venderSumaPuntosYSubeDeNivel() {
        Sale v = vender("255.90", 0, false);
        assertEquals(25, v.getLoyaltyPointsEarned());
        assertEstado(225, 505, 280, "5055.90");
        assertEquals("plata", cuenta.getTier());
        assertEquals(LocalDate.now(), cuenta.getLastPurchaseDate());
        // La siguiente ya gana con el multiplicador de plata.
        assertEquals(12, vender("100", 0, false).getLoyaltyPointsEarned());
    }

    @Test
    void canjearRebajaYLosPuntosSeGananSobreLoPagado() {
        Sale v = vender("100", 150, false);             // 150 puntos = Q 15
        assertEquals(n("15.00"), v.getLoyaltyDiscount());
        assertEquals(8, v.getLoyaltyPointsEarned());
        assertEstado(58, 488, 430, "4885.00");
        assertEquals(List.of("redeemed", "earned"), movimientos.stream().map(LoyaltyMovement::getMovementType).toList());
    }

    @Test
    void anularLaVentaDejaLaCuentaComoEstaba() {
        servicio().anular(vender("100", 150, false));
        assertEstado(200, 480, 280, "4800.00");
        assertEquals(200, 200 + movimientos.stream().mapToInt(LoyaltyMovement::getPoints).sum(), "el historial cuadra con el saldo");
    }

    @Test
    void laNotaDeCreditoDeshaceSuParteYAnularlaLaDevuelve() {
        Sale v = vender("100", 150, false);             // pagó 85: ganó 8, canjeó 150
        Sale mitad = nota(v, "42.50", "42.50");
        assertEquals(4, mitad.getLoyaltyPointsEarned());
        assertEquals(75, mitad.getLoyaltyPointsRedeemed());
        assertEstado(58 + 71, 484, 355, "4842.50");
        Sale resto = nota(v, "42.50", "85");
        assertEstado(200, 480, 280, "4800.00");
        servicio().anular(resto);
        assertEstado(58 + 71, 484, 355, "4842.50");
    }

    @Test
    void siYaGastoLosPuntosQuedaDebiendo() {
        Sale v = vender("1000", 0, false);              // +100
        vender("50", 300, false);                        // canjea los 300 que tenía
        servicio().anular(v);
        assertTrue(cuenta.getPointsBalance() < 0);
    }

    @Test
    void noSeCanjeaMasDeLoQueHayNiDeLoQueVale() {
        assertTrue(noCanjea("100", 201).contains("Ana tiene 200 puntos"));
        assertTrue(noCanjea("10", 150).contains("canjea menos"));
        assertTrue(noCanjea("100", -5).contains("negativos"));
        modulos = List.of("core");
        assertTrue(noCanjea("100", 10).contains("plan"));
        modulos = List.of("commercial");
        ana.setId(30L);
        assertTrue(noCanjea("100", 10).contains("no está inscrito"));
    }

    @Test
    void elCreditoNoDaPuntosSalvoQueSeConfigurePeroSiCuentaComoCompra() {
        assertEquals(0, vender("1000", 0, true).getLoyaltyPointsEarned());
        assertEstado(200, 480, 280, "5800");
        Program p = programa;
        programa = new Program(p.pointsPerQ10(), p.pointValue(), 0, true, p.tiers(), p.bonuses());
        assertEquals(100, vender("1000", 0, true).getLoyaltyPointsEarned());
    }

    @Test
    void quienNoEsMiembroOUnaEmpresaSinElModuloNoMueveNada() {
        modulos = List.of("core");
        assertEquals(0, vender("1000", 0, false).getLoyaltyPointsEarned());
        modulos = List.of("commercial");
        ana.setId(30L);
        assertEquals(0, vender("1000", 0, false).getLoyaltyPointsEarned());
        assertEstado(200, 480, 280, "4800");
    }

    // ── Apoyo ──

    private Sale venta(String total) {
        Sale v = new Sale();
        v.setId(ids++);
        v.setCompanyId(EMPRESA);
        v.setClient(ana);
        v.setDocNumber("FAC-" + v.getId());
        v.setTotal(n(total));
        return v;
    }

    private Sale vender(String total, int canje, boolean credito) {
        Sale v = venta(total);
        v.setCredit(credito);
        v.setTotal(v.getTotal().subtract(servicio().canjear(v, canje, v.getTotal())));
        servicio().registrar(v);
        return v;
    }

    private Sale nota(Sale v, String total, String acreditado) {
        Sale n = venta(total);
        n.setDocType("NCRE");
        n.setRelatedSaleId(v.getId());
        notas.add(n);
        servicio().acreditar(v, n, n(acreditado));
        return n;
    }

    private String noCanjea(String total, int puntos) {
        return assertThrows(IllegalStateException.class,
                () -> servicio().canjear(venta(total), puntos, n(total))).getMessage();
    }

    private void assertEstado(int saldo, int ganados, int canjeados, String gastado) {
        assertEquals(List.of(saldo, ganados, canjeados),
                List.of(cuenta.getPointsBalance(), cuenta.getPointsEarned(), cuenta.getPointsRedeemed()));
        assertEquals(0, n(gastado).compareTo(cuenta.getTotalSpent()), "gastado " + cuenta.getTotalSpent());
    }

    private SaleLoyaltyService servicio() {
        return new SaleLoyaltyService(
                repo(LoyaltyAccountRepository.class, Map.of(
                        "lockByClient", a -> a[1].equals(29L) ? Optional.of(3L) : Optional.empty(),
                        "lockFor", a -> Optional.of(3L),
                        "findByIdAndCompanyId", a -> Optional.of(cuenta))),
                repo(LoyaltyMovementRepository.class, Map.of("save", a -> {
                    movimientos.add((LoyaltyMovement) a[0]);
                    return a[0];
                })),
                new LoyaltyProgramService(null, null, null) {
                    @Override public Program load(Long companyId) { return programa; }
                },
                new SubscriptionService(null, null, null, null, null) {
                    @Override public List<String> modules(Long companyId) { return modulos; }
                },
                repo(SaleRepository.class, Map.of(
                        "findByCompanyIdAndRelatedSaleIdAndStatusNot", a -> List.copyOf(notas),
                        "ultimaCompra", a -> Optional.empty())));
    }

    @SuppressWarnings("unchecked")
    private static <T> T repo(Class<T> tipo, Map<String, Function<Object[], Object>> metodos) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = metodos.get(m.getName());
            if (f == null) throw new AssertionError("No se esperaba " + m.getName());
            return f.apply(args);
        });
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }
}
