package com.erp_maya.bank.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.domain.JournalTemplateLine;
import com.erp_maya.accounting.domain.PostingRule;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.AccountingPeriodRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.repository.PostingRuleRepository;
import com.erp_maya.accounting.service.DefaultPostingTemplates;
import com.erp_maya.accounting.service.PeriodGuard;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.bank.domain.BankAccount;
import com.erp_maya.bank.domain.BankMovement;
import com.erp_maya.bank.domain.BankReconciliation;
import com.erp_maya.bank.dto.BankDtos;
import com.erp_maya.bank.repository.BankAccountRepository;
import com.erp_maya.bank.repository.BankMovementRepository;
import com.erp_maya.bank.repository.BankReconciliationRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.sequence.service.DocumentSequenceService;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El saldo en libros, la conciliación a una fecha y lo que deja partida: saldos iniciales, comisiones y transferencias. */
class BankServiceTest {

    private static final long EMPRESA = 7L;
    private static final LocalDate HOY = LocalDate.now();

    private final List<Account> plan = List.of(contable(11L, "110102", true), contable(12L, "110103", true), contable(10L, "1101", false),
            contable(20L, "310201", true), contable(21L, "610101", true), contable(22L, "420101", true), contable(23L, "110401", true));
    private final List<BankAccount> cuentas = new ArrayList<>();
    private final List<BankMovement> movimientos = new ArrayList<>();
    private final List<BankReconciliation> conciliaciones = new ArrayList<>();
    private final List<JournalEntry> libro = new ArrayList<>();
    private final List<Object> apartadas = new ArrayList<>();
    private final Company empresa = new Company();
    private String bancoPorDefecto;
    private String estadoDelMes = "open";
    private boolean conPlantillas = true;
    private final BankService servicio = servicio();

    // ── Cuentas ──────────────────────────────────────────────────────────

    @Test
    void laCuentaNuevaQuedaActivaAunqueLaPantallaDigaActiva() {
        BankDtos.AccountResponse a = servicio.create(pedido("001", "activa", "500", 11L));
        assertEquals("active", a.status());
        assertEquals(new BigDecimal("500.00"), a.balance());
        assertEquals(a.balance(), a.bookBalance());
        assertEquals(11L, a.glAccountId());
        assertEquals("inactive", servicio.create(pedido("002", "Inactiva", null, null)).status());
        assertEquals("active", servicio.create(pedido("003", null, null, null)).status());
    }

    @Test
    void laCuentaContableTieneQueExistirYSerDeDetalle() {
        assertThrows(ResourceNotFoundException.class, () -> servicio.create(pedido("001", "active", "0", 99L)));
        assertTrue(falla(() -> servicio.create(pedido("001", "active", "0", 10L))).contains("1101 · Cuenta 1101 agrupa a otras"));
        servicio.create(pedido("001", "active", "0", 11L));
        assertEquals("Ya hay una cuenta bancaria con el número 001.", falla(() -> servicio.create(pedido("001", "active", "0", 11L))));
    }

    @Test
    void corregirLaCuentaNoTocaSuSaldo() {
        long id = cuenta("A", "GTQ", "1000", null);
        servicio.addMovement(id, mov("250", HOY));
        BankDtos.AccountResponse a = servicio.update(id, new BankDtos.AccountRequest("A", "Otro banco", "ahorro", "GTQ", "A", "Nueva",
                null, "active", null, 12L, true, null, null, null, null));
        igual("1250", a.balance());
        assertEquals("Nueva", a.alias());
        assertEquals(12L, a.glAccountId());
        assertTrue(libro.isEmpty());   // la partida del saldo inicial es solo al crearla
        // Con movimientos en quetzales, ya no puede pasar a dólares.
        assertTrue(falla(() -> servicio.update(id, new BankDtos.AccountRequest("A", null, null, "USD", null, "Nueva", null, null, null, null, null, null, null, null, null)))
                .contains("ya tiene movimientos"));
    }

    // ── A cuál entran las ventas ─────────────────────────────────────────

    @Test
    void soloUnaCuentaRecibeLaTarjetaYOtraLasTransferencias() {
        long a = servicio.create(recibe("A", "GTQ", "active", true, true)).id();
        long b = servicio.create(recibe("B", "GTQ", "active", true, false)).id();   // se la quita a la primera
        assertFalse(servicio.get(a).receivesCard());
        assertTrue(servicio.get(a).receivesTransfer());
        assertTrue(servicio.get(b).receivesCard());

        // Sin decir nada queda como estaba; una inactiva ya no recibe.
        servicio.update(b, recibe("B", "GTQ", "active", null, null));
        assertTrue(servicio.get(b).receivesCard());
        servicio.update(b, recibe("B", "GTQ", "inactive", null, null));
        assertFalse(servicio.get(b).receivesCard());
    }

    @Test
    void lasVentasNoEntranAUnaCuentaEnOtraMoneda() {
        assertEquals("Las ventas se cobran en GTQ y D está en USD: elige una cuenta en GTQ.",
                falla(() -> servicio.create(recibe("D", "USD", "active", true, null))));
    }

    private static BankDtos.AccountRequest recibe(String codigo, String moneda, String estado, Boolean tarjeta, Boolean transferencia) {
        return new BankDtos.AccountRequest(codigo, "Banco", "monetaria", moneda, codigo, codigo, BigDecimal.ZERO, estado, null, 11L,
                null, null, null, tarjeta, transferencia);
    }

    // ── Saldo en libros ──────────────────────────────────────────────────

    @Test
    void elSaldoEnLibrosSigueALosMovimientosYElCorridoVaPorFecha() {
        long id = cuenta("A", "GTQ", "1000", null);
        servicio.addMovement(id, mov("500", HOY.minusDays(1)));
        servicio.addMovement(id, mov("-200", HOY.minusDays(10)));   // se anota después, con fecha anterior
        BankDtos.AccountResponse a = servicio.get(id);
        igual("1300", a.balance());
        igual("1300", a.bookBalance());
        assertEquals(HOY.minusDays(1), a.lastMovementDate());
        assertEquals(List.of("1300", "800"), servicio.listMovements(id).stream()
                .map(m -> m.runningBalance().stripTrailingZeros().toPlainString()).toList());
    }

    @Test
    void seConciliaContraElSaldoDeEseDia() {
        long id = cuenta("A", "GTQ", "1000", null);
        LocalDate corte = HOY.minusDays(5);
        servicio.addMovement(id, mov("500", corte));
        servicio.addMovement(id, mov("-200", corte.plusDays(1)));   // el estado de cuenta todavía no lo trae

        BankDtos.ReconcileResponse mal = servicio.reconcile(id, new BankDtos.ReconcileRequest(corte, new BigDecimal("1490"), null));
        igual("1500", mal.bookBalance());
        igual("-10", mal.difference());
        assertEquals("open", mal.status());
        assertTrue(movimientos.stream().noneMatch(BankMovement::getReconciled));
        igual("-10", servicio.get(id).lastDifference());

        BankDtos.ReconcileResponse bien = servicio.reconcile(id, new BankDtos.ReconcileRequest(corte, new BigDecimal("1500"), null));
        assertEquals("reconciled", bien.status());
        assertEquals(List.of(true, false), movimientos.stream().map(BankMovement::getReconciled).toList());
        igual("0", servicio.list().get(0).lastDifference());   // manda la última, aunque sean del mismo día
        igual("1500", servicio.list().get(0).lastStatementBalance());
    }

    // ── Saldo inicial ────────────────────────────────────────────────────

    @Test
    void elSaldoInicialDejaSuPartidaSoloSiSePide() {
        servicio.create(inicial("001", "GTQ", "5000", false, null));
        servicio.create(inicial("002", "GTQ", "0", true, null));
        assertTrue(libro.isEmpty());

        long id = servicio.create(inicial("003", "GTQ", "5000", true, null)).id();
        assertEquals(List.of("110102 5000.00 0.00", "310201 0.00 5000.00"), lineas());
        JournalEntry e = libro.get(0);
        assertEquals("bank_opening", e.getSourceType());
        assertEquals(id, e.getSourceId());
        assertEquals("Saldo inicial de 003", e.getDescription());
        assertEquals(HOY.withDayOfMonth(1), e.getEntryDate());
        assertTrue(movimientos.isEmpty());   // no es un movimiento del banco
    }

    @Test
    void enSobregiroLaPartidaQuedaAlReves() {
        servicio.create(inicial("001", "GTQ", "-200", true, null));
        assertEquals(List.of("110102 0.00 200.00", "310201 200.00 0.00"), lineas());
    }

    @Test
    void enDolaresElSaldoInicialVaEnQuetzales() {
        assertEquals("La cuenta 001 está en USD: indica cuánto vale su saldo inicial en GTQ.",
                falla(() -> servicio.create(inicial("001", "USD", "100", true, null))));
        cuentas.clear();   // el error deshace la transacción
        igual("100", servicio.create(inicial("001", "USD", "100", true, "780")).balance());
        assertEquals(List.of("110102 780.00 0.00", "310201 0.00 780.00"), lineas());
        assertTrue(falla(() -> servicio.create(new BankDtos.AccountRequest("002", null, null, "GTQ", null, null, BigDecimal.TEN, null, null, 11L,
                true, HOY.plusDays(1), null, null, null))).contains("no puede ser futura"));
    }

    // ── Lo que cobra y paga el banco ─────────────────────────────────────

    @Test
    void laComisionSaleYElInteresEntraCadaUnoConSuPartida() {
        long id = cuenta("A", "GTQ", "1000", 11L);
        BankDtos.MovementResponse c = servicio.recordEntry(id, anota("comision", "35", null, null));
        igual("-35", c.amount());
        igual("965", c.runningBalance());
        assertEquals("Comisión del banco", c.description());
        servicio.recordEntry(id, new BankDtos.EntryRequest("interes", new BigDecimal("4.10"), null, null, HOY, " Interés de diciembre ", " NC-9 "));
        igual("969.10", servicio.get(id).balance());
        assertEquals(List.of("610101 35.00 0.00", "110102 0.00 35.00", "110102 4.10 0.00", "420101 0.00 4.10"), lineas());
        assertEquals("Interés de diciembre · A", libro.get(1).getDescription());
        assertEquals("NC-9", libro.get(1).getReference());
        assertEquals("bank_movement", libro.get(1).getSourceType());
        assertEquals(movimientos.get(1).getId(), libro.get(1).getSourceId());
    }

    /** Lo que pide el error: anotar la comisión que falta y que la conciliación cuadre. */
    @Test
    void conLaComisionAnotadaLaConciliacionCuadra() {
        long id = cuenta("A", "GTQ", "1000", 11L);
        igual("-35", servicio.reconcile(id, new BankDtos.ReconcileRequest(HOY, new BigDecimal("965"), null)).difference());
        servicio.recordEntry(id, anota("comision", "35", null, null));
        assertEquals("reconciled", servicio.reconcile(id, new BankDtos.ReconcileRequest(HOY, new BigDecimal("965"), null)).status());
        assertTrue(movimientos.stream().allMatch(BankMovement::getReconciled));
    }

    @Test
    void otroCargoUOtroAbonoVanContraLaCuentaElegida() {
        long id = cuenta("A", "GTQ", "1000", 11L);
        servicio.recordEntry(id, anota("cargo", "10", null, 23L));
        servicio.recordEntry(id, anota("abono", "10", null, 21L));
        igual("1000", servicio.get(id).balance());
        assertEquals(List.of("110401 10.00 0.00", "110102 0.00 10.00", "110102 10.00 0.00", "610101 0.00 10.00"), lineas());
    }

    @Test
    void enUnaCuentaEnDolaresSePideCuantoValeEnQuetzales() {
        long id = cuenta("D", "USD", "500", 12L);
        assertEquals("La cuenta D está en USD: indica cuánto vale el movimiento en GTQ.",
                falla(() -> servicio.recordEntry(id, anota("comision", "5", null, null))));
        servicio.recordEntry(id, anota("comision", "5", "39", null));
        igual("495", servicio.get(id).balance());
        assertEquals(List.of("610101 39.00 0.00", "110103 0.00 39.00"), lineas());
    }

    @Test
    void loQueNoSePuedeAnotar() {
        long id = cuenta("A", "GTQ", "1000", 11L);
        assertTrue(falla(() -> servicio.recordEntry(id, anota("deposito", "5", null, null))).contains("«deposito»"));
        assertEquals("El monto tiene que ser mayor que cero.", falla(() -> servicio.recordEntry(id, anota("comision", "-5", null, null))));
        assertEquals("Elige la cuenta contable de la contrapartida.", falla(() -> servicio.recordEntry(id, anota("cargo", "5", null, null))));
        assertTrue(falla(() -> servicio.recordEntry(id, anota("abono", "5", null, 11L))).contains("la cuenta contable del propio banco"));
        assertTrue(falla(() -> servicio.recordEntry(id, new BankDtos.EntryRequest("comision", BigDecimal.ONE, null, null, HOY.plusDays(1), null, null)))
                .contains("no puede ser futura"));
        cuentas.get(0).setStatus("inactive");
        assertEquals("La cuenta A está inactiva.", falla(() -> servicio.recordEntry(id, anota("comision", "5", null, null))));
        assertTrue(movimientos.isEmpty());

        // Sin plantilla dice cuál falta y dónde asociarla.
        cuentas.get(0).setStatus("active");
        conPlantillas = false;
        assertTrue(falla(() -> servicio.recordEntry(id, anota("comision", "5", null, null))).contains("«Comisión del banco»"));
    }

    // ── Cobros y pagos en otra moneda ────────────────────────────────────

    @Test
    void enUnaCuentaEnDolaresHayQueDecirCuantosSeMovieron() {
        long q = cuenta("Q", "GTQ", "0", 11L), usd = cuenta("D", "USD", "0", 12L);
        igual("780", servicio.amountFor(q, new BigDecimal("780"), null));
        igual("780", servicio.amountFor(q, new BigDecimal("780"), new BigDecimal("780.00")));
        assertTrue(falla(() -> servicio.amountFor(q, new BigDecimal("780"), new BigDecimal("100"))).contains("lo mismo que el monto"));
        igual("100", servicio.amountFor(usd, new BigDecimal("780"), new BigDecimal("100")));
        assertEquals("La cuenta D está en USD: indica cuánto se movió en esa moneda.", falla(() -> servicio.amountFor(usd, new BigDecimal("780"), null)));
        assertNull(servicio.foreignCurrency("GTQ"));
        assertEquals("USD", servicio.foreignCurrency("USD"));
    }

    // ── Transferencias ───────────────────────────────────────────────────

    @Test
    void laTransferenciaMueveLasDosCuentasYDejaSuPartida() {
        long a = cuenta("A", "GTQ", "1000", 11L), b = cuenta("B", "GTQ", "50", 12L);
        BankDtos.TransferResponse r = servicio.transfer(traslado(a, b, "300", null, null));
        assertEquals("TRF-000001", r.reference());
        assertEquals(List.of("-300", "300"), montos());
        assertTrue(movimientos.stream().allMatch(m -> "TRF-000001".equals(m.getReference()) && "transferencia".equals(m.getMovementType())));
        igual("700", servicio.get(a).balance());
        igual("350", servicio.get(b).balance());
        assertEquals(List.of(List.of(a, b)), apartadas);

        assertEquals(List.of("110103 300.00 0.00", "110102 0.00 300.00"), lineas());
        assertEquals("bank_transfer", libro.get(0).getSourceType());
        assertEquals(movimientos.get(0).getId(), libro.get(0).getSourceId());
        assertNotNull(r.journalEntryId());
    }

    @Test
    void siLasDosUsanLaMismaCuentaContableNoHayPartida() {
        bancoPorDefecto = "11";
        long a = cuenta("A", "GTQ", "1000", 11L), b = cuenta("B", "GTQ", "0", null);
        assertNull(servicio.transfer(traslado(a, b, "300", null, null)).journalEntryId());
        assertTrue(libro.isEmpty());
        assertEquals(2, movimientos.size());
    }

    @Test
    void entreMonedasDistintasSePideLoQueEntroYLaPartidaVaEnLaDeLaEmpresa() {
        long q = cuenta("Q", "GTQ", "10000", 11L), usd = cuenta("D", "USD", "500", 12L);
        assertTrue(falla(() -> servicio.transfer(traslado(q, usd, "7800", null, null))).contains("indica cuánto entró en D (USD)"));
        servicio.transfer(traslado(q, usd, "7800", "1000", null));
        igual("2200", servicio.get(q).balance());
        igual("1500", servicio.get(usd).balance());
        servicio.transfer(traslado(usd, q, "100", "775", null));
        assertEquals(List.of("110103 7800.00 0.00", "110102 0.00 7800.00", "110102 775.00 0.00", "110103 0.00 775.00"), lineas());
    }

    @Test
    void entreDosCuentasEnDolaresSePideSuValorEnQuetzales() {
        long a = cuenta("A", "USD", "900", 11L), b = cuenta("B", "USD", "0", 12L);
        assertTrue(falla(() -> servicio.transfer(traslado(a, b, "100", null, null))).contains("cuánto vale la transferencia en GTQ"));
        servicio.transfer(traslado(a, b, "100", null, "780"));
        assertEquals(List.of("110103 780.00 0.00", "110102 0.00 780.00"), lineas().subList(0, 2));
    }

    @Test
    void loQueNoSePuedeTransferir() {
        long a = cuenta("A", "GTQ", "100", 11L), b = cuenta("B", "GTQ", "0", 12L);
        assertEquals("Elige dos cuentas distintas.", falla(() -> servicio.transfer(traslado(a, a, "10", null, null))));
        assertEquals("El monto tiene que ser mayor que cero.", falla(() -> servicio.transfer(traslado(a, b, "0", null, null))));
        assertEquals("El monto tiene que ser mayor que cero.", falla(() -> servicio.transfer(traslado(a, b, "-5", null, null))));
        assertEquals("El saldo de A no alcanza: tiene Q 100.00.", falla(() -> servicio.transfer(traslado(a, b, "100.01", null, null))));
        assertTrue(falla(() -> servicio.transfer(traslado(a, b, "50", "60", null))).contains("entra lo mismo que sale"));
        assertTrue(falla(() -> servicio.transfer(new BankDtos.TransferRequest(a, b, BigDecimal.TEN, null, null, HOY.plusDays(1), null, null)))
                .contains("no puede ser futura"));
        assertThrows(ResourceNotFoundException.class, () -> servicio.transfer(traslado(a, 99L, "10", null, null)));
        cuentas.get(1).setStatus("inactive");
        assertEquals("La cuenta B está inactiva.", falla(() -> servicio.transfer(traslado(a, b, "10", null, null))));
        assertTrue(movimientos.isEmpty());
        assertTrue(libro.isEmpty());

        // Si la persona confirma que así fue, se registra y queda en negativo.
        cuentas.get(1).setStatus("active");
        servicio.transfer(new BankDtos.TransferRequest(a, b, new BigDecimal("150"), null, null, HOY, null, true));
        igual("-50", servicio.get(a).balance());
    }

    /** El error sale antes de terminar: la transacción deshace también los dos movimientos. */
    @Test
    void enUnMesCerradoFallaTodaLaTransferencia() {
        long a = cuenta("A", "GTQ", "100", 11L), b = cuenta("B", "GTQ", "0", 12L);
        estadoDelMes = "closed";
        assertTrue(falla(() -> servicio.transfer(traslado(a, b, "10", null, null))).contains("está cerrado"));
        assertTrue(libro.isEmpty());
    }

    @Test
    void sinCuentaContableDiceCualEsYDondeAsignarla() {
        long a = cuenta("A", "GTQ", "100", null), b = cuenta("B", "GTQ", "0", 12L);
        assertEquals("La cuenta bancaria A no tiene cuenta contable asignada. Asígnala en Bancos y Cuentas.",
                falla(() -> servicio.transfer(traslado(a, b, "10", null, null))));
        bancoPorDefecto = "11";
        assertEquals(11L, servicio.glAccountFor(a));
        assertEquals(12L, servicio.glAccountFor(b));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private long cuenta(String codigo, String moneda, String saldo, Long contable) {
        return servicio.create(new BankDtos.AccountRequest(codigo, "Banco", "monetaria", moneda, codigo, codigo,
                new BigDecimal(saldo), "active", null, contable, null, null, null, null, null)).id();
    }

    private static BankDtos.AccountRequest pedido(String codigo, String estado, String saldo, Long contable) {
        return new BankDtos.AccountRequest(codigo, "Banco", "monetaria", null, codigo, "Cuenta " + codigo,
                saldo == null ? null : new BigDecimal(saldo), estado, null, contable, null, null, null, null, null);
    }

    private static BankDtos.MovementRequest mov(String monto, LocalDate fecha) {
        return new BankDtos.MovementRequest(new BigDecimal(monto), "deposito", "x", null, fecha);
    }

    private static BankDtos.EntryRequest anota(String clase, String monto, String base, Long contra) {
        return new BankDtos.EntryRequest(clase, new BigDecimal(monto), base == null ? null : new BigDecimal(base), contra, HOY, null, null);
    }

    private static BankDtos.AccountRequest inicial(String codigo, String moneda, String saldo, boolean partida, String base) {
        return new BankDtos.AccountRequest(codigo, "Banco", "monetaria", moneda, codigo, null, new BigDecimal(saldo), "active", null, 11L,
                partida, HOY.withDayOfMonth(1), base == null ? null : new BigDecimal(base), null, null);
    }

    private static BankDtos.TransferRequest traslado(Long de, Long a, String monto, String recibe, String base) {
        return new BankDtos.TransferRequest(de, a, new BigDecimal(monto), recibe == null ? null : new BigDecimal(recibe),
                base == null ? null : new BigDecimal(base), HOY, "Para la planilla", null);
    }

    private List<String> montos() {
        return movimientos.stream().map(m -> m.getAmount().stripTrailingZeros().toPlainString()).toList();
    }

    private List<String> lineas() {
        return libro.stream().flatMap(e -> e.getLines().stream())
                .map(l -> l.getAccount().getCode() + " " + l.getDebit() + " " + l.getCredit()).toList();
    }

    private static String falla(Executable e) {
        return assertThrows(IllegalStateException.class, e).getMessage();
    }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, new BigDecimal(esperado).compareTo(real), "esperaba " + esperado + " y fue " + real);
    }

    /** La plantilla con que nace la empresa para ese caso. */
    private Optional<PostingRule> regla(Object caso) {
        return DefaultPostingTemplates.TEMPLATES.stream().filter(t -> conPlantillas && t.useCase().code().equals(caso)).findFirst().map(d -> {
            JournalTemplate t = new JournalTemplate();
            t.setUseCase(d.useCase().code());
            t.setName(d.name());
            t.setActive(true);
            d.lines().forEach(l -> {
                JournalTemplateLine linea = new JournalTemplateLine();
                linea.setSide(l.side());
                linea.setAccount(plan.stream().filter(c -> c.getCode().equals(l.accountCode())).findFirst().orElse(null));
                linea.setUsesDocumentAccount(l.usesDocumentAccount());
                linea.setAmounts(String.join(",", l.amounts()));
                linea.setDescription(l.description());
                linea.setUseCostCenter(l.useCostCenter());
                t.addLine(linea);
            });
            PostingRule r = new PostingRule();
            r.setTemplate(t);
            r.setActive(true);
            return r;
        });
    }

    private static Account contable(Long id, String codigo, boolean detalle) {
        Account a = new Account();
        a.setId(id);
        a.setCompanyId(EMPRESA);
        a.setCode(codigo);
        a.setName("Cuenta " + codigo);
        a.setAllowsEntries(detalle);
        return a;
    }

    private BankService servicio() {
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(EMPRESA);
        empresa.setBaseCurrency("GTQ");
        Comparator<BankMovement> reciente = Comparator.comparing(BankMovement::getMovementDate).thenComparing(BankMovement::getId).reversed();

        BankAccountRepository cuentasRepo = falso(BankAccountRepository.class, Map.of(
                "save", a -> guardar(cuentas, (BankAccount) a[0], (c, id) -> c.setId(id)),
                "update", a -> a[0],
                "findByCompanyId", a -> cuentas,
                "findByIdAndCompanyId", a -> cuentas.stream().filter(c -> c.getId().equals(a[0])).findFirst(),
                "clearCard", a -> quitar(a[1], c -> c.setReceivesCard(false)),
                "clearTransfer", a -> quitar(a[1], c -> c.setReceivesTransfer(false)),
                "existsByCompanyIdAndAccountCode", a -> cuentas.stream().anyMatch(c -> c.getAccountCode().equals(a[1])),
                "lockFor", a -> {
                    if (((List<?>) a[1]).size() > 1) apartadas.add(a[1]);
                    return a[1];
                }));
        BankMovementRepository movsRepo = falso(BankMovementRepository.class, Map.of(
                "save", a -> guardar(movimientos, (BankMovement) a[0], (m, id) -> m.setId(100 + id)),
                "existsByBankAccountId", a -> deLaCuenta(a[0]).findAny().isPresent(),
                "findByCompanyIdAndBankAccountIdOrderByMovementDateDescAndIdDesc", a -> deLaCuenta(a[1]).sorted(reciente).toList(),
                "sumAfter", a -> deLaCuenta(a[1]).filter(m -> m.getMovementDate().isAfter((LocalDate) a[2]))
                        .map(BankMovement::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add),
                "reconcileUntil", a -> {
                    var hasta = deLaCuenta(a[1]).filter(m -> !m.getMovementDate().isAfter((LocalDate) a[2])).toList();
                    hasta.forEach(m -> m.setReconciled(true));
                    return (long) hasta.size();
                }));
        Function<Object[], Object> ultimas = a -> conciliaciones.stream()
                .filter(r -> a.length == 1 || r.getBankAccount().getId().equals(a[1]))
                .sorted(Comparator.comparing(BankReconciliation::getStatementDate).thenComparing(BankReconciliation::getId).reversed()).toList();
        BankReconciliationRepository concRepo = falso(BankReconciliationRepository.class, Map.of(
                "save", a -> guardar(conciliaciones, (BankReconciliation) a[0], (r, id) -> r.setId(id)),
                "findByCompanyIdOrderByStatementDateDescAndIdDesc", ultimas,
                "findByCompanyIdAndBankAccountIdOrderByStatementDateDescAndIdDesc", ultimas));

        AccountRepository planRepo = falso(AccountRepository.class, Map.of(
                "findById", a -> plan.stream().filter(c -> c.getId().equals(a[0])).findFirst(),
                "findByIdAndCompanyId", a -> plan.stream().filter(c -> c.getId().equals(a[0])).findFirst()));
        AccountingPeriod mes = new AccountingPeriod();
        mes.setId(1L);
        mes.setName("Este mes");
        mes.setStartDate(HOY.withDayOfMonth(1));
        mes.setEndDate(HOY.withDayOfMonth(1).plusMonths(1).minusDays(1));
        AccountingPeriodRepository meses = falso(AccountingPeriodRepository.class, Map.of(
                "findByCompanyIdOrderByStartDateDesc", a -> {
                    mes.setStatus(estadoDelMes);
                    return List.of(mes);
                },
                "lockForEntry", a -> Optional.of(estadoDelMes)));
        JournalEntryRepository libroRepo = falso(JournalEntryRepository.class, Map.of(
                "save", a -> guardar(libro, (JournalEntry) a[0], (e, id) -> e.setId(id))));
        CompanySettingRepository ajustes = falso(CompanySettingRepository.class, Map.of(
                "findByCompanyIdAndSettingKey", a -> Optional.ofNullable(bancoPorDefecto).filter(x -> "posting.bank".equals(a[1])).map(x -> {
                    CompanySetting s = new CompanySetting();
                    s.setSettingValue(x);
                    return s;
                })));
        PostingRuleRepository reglas = falso(PostingRuleRepository.class, Map.of("findByCompanyIdAndUseCase", a -> regla(a[1])));
        PostingService posting = new PostingService(libroRepo, planRepo, new PeriodGuard(meses), ajustes, reglas, tenant);
        DocumentSequenceService numeros = new DocumentSequenceService(null, null, null) {
            private int n;
            @Override public String next(String tipo, String serie) { return tipo + "-" + String.format("%06d", ++n); }
        };
        return new BankService(cuentasRepo, movsRepo, concRepo, planRepo,
                falso(CompanyRepository.class, Map.of("findById", a -> Optional.of(empresa))), posting, numeros, tenant);
    }

    private long quitar(Object menos, java.util.function.Consumer<BankAccount> marca) {
        cuentas.stream().filter(c -> !c.getId().equals(menos)).forEach(marca);
        return 1L;
    }

    private Stream<BankMovement> deLaCuenta(Object id) {
        return movimientos.stream().filter(m -> m.getBankAccount().getId().equals(id));
    }

    private static <E> E guardar(List<E> lista, E nuevo, java.util.function.BiConsumer<E, Long> numerar) {
        lista.add(nuevo);
        numerar.accept(nuevo, (long) lista.size());
        return nuevo;
    }

    /** Lo que no está en `metodos` falla: así se nota si una operación toca algo que no debe. */
    private static <T> T falso(Class<T> tipo, Map<String, Function<Object[], Object>> metodos) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> {
            Function<Object[], Object> f = metodos.get(m.getName());
            if (f == null) throw new AssertionError("no se esperaba " + tipo.getSimpleName() + "." + m.getName());
            return f.apply(args);
        }));
    }
}
