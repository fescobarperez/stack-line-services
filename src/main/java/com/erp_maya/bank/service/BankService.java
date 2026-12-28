package com.erp_maya.bank.service;

import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.service.AccountStatusRules;
import com.erp_maya.accounting.service.PostingCase;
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
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Cuentas bancarias, sus movimientos, transferencias y conciliaciones.
 *
 * El saldo de la cuenta es el de los libros: el inicial más lo que se ha
 * registrado. El del banco solo se conoce por su estado de cuenta, y es lo que
 * se compara al conciliar.
 */
@Singleton
public class BankService {

    private final BankAccountRepository accounts;
    private final BankMovementRepository movements;
    private final BankReconciliationRepository reconciliations;
    private final AccountRepository glAccounts;
    private final CompanyRepository companies;
    private final PostingService posting;
    private final DocumentSequenceService sequences;
    private final TenantContext tenant;

    public BankService(BankAccountRepository accounts, BankMovementRepository movements,
                       BankReconciliationRepository reconciliations, AccountRepository glAccounts,
                       CompanyRepository companies, PostingService posting, DocumentSequenceService sequences,
                       TenantContext tenant) {
        this.accounts = accounts;
        this.movements = movements;
        this.reconciliations = reconciliations;
        this.glAccounts = glAccounts;
        this.companies = companies;
        this.posting = posting;
        this.sequences = sequences;
        this.tenant = tenant;
    }

    // ── Cuentas ───────────────────────────────────────────────────────────
    @Transactional
    public List<BankDtos.AccountResponse> list() {
        Long companyId = tenant.getCompanyId();
        Map<Long, BankReconciliation> ultimas = reconciliations.findByCompanyIdOrderByStatementDateDescAndIdDesc(companyId)
                .stream().collect(Collectors.toMap(r -> r.getBankAccount().getId(), Function.identity(), (nueva, vieja) -> nueva));
        return accounts.findByCompanyId(companyId).stream().map(a -> toAccount(a, ultimas.get(a.getId()))).toList();
    }

    @Transactional
    public BankDtos.AccountResponse get(Long id) {
        return toAccount(find(id), ultima(id));
    }

    @Transactional
    public BankDtos.AccountResponse create(BankDtos.AccountRequest req) {
        exigirCodigoLibre(req.accountCode());
        BankAccount a = new BankAccount();
        a.setCompanyId(tenant.getCompanyId());
        apply(a, req);
        a.setBalance(redondo(req.balance()));
        a.setBookBalance(a.getBalance());
        BankAccount guardada = accounts.save(a);
        if (Boolean.TRUE.equals(req.postOpening())) contabilizarSaldoInicial(guardada, req);
        return toAccount(guardada, null);
    }

    /** Lo que ya había en el banco entra al libro. Un sobregiro va con signo: la misma plantilla queda al revés. */
    private void contabilizarSaldoInicial(BankAccount a, BankDtos.AccountRequest req) {
        BigDecimal saldo = a.getBalance();
        if (saldo.signum() == 0) return;
        BigDecimal valor = enLibros(a, saldo.abs(), req.openingBaseAmount(), "su saldo inicial");
        posting.postCase(PostingCase.BANCO_SALDO_INICIAL, "bank_opening", a.getId(),
                noFutura(req.openingDate(), "La fecha del saldo inicial no puede ser futura."),
                "Saldo inicial de " + nombre(a), null, nombre(a),
                Map.of("saldo", saldo.signum() < 0 ? valor.negate() : valor), cuentaContable(a), null);
    }

    /** Corrige sus datos. El saldo no se toca: lo llevan sus movimientos. */
    @Transactional
    public BankDtos.AccountResponse update(Long id, BankDtos.AccountRequest req) {
        BankAccount a = apartar(id);
        if (!a.getAccountCode().equals(req.accountCode())) exigirCodigoLibre(req.accountCode());
        if (!a.getCurrency().equals(moneda(req)) && movements.existsByBankAccountId(id)) {
            throw new IllegalStateException("La moneda de " + nombre(a) + " no se puede cambiar porque ya tiene movimientos.");
        }
        apply(a, req);
        return toAccount(accounts.update(a), ultima(id));
    }

    // ── Movimientos ───────────────────────────────────────────────────────
    @Transactional
    public List<BankDtos.MovementResponse> listMovements(Long accountId) {
        // El saldo que iba quedando se calcula hacia atrás desde el de hoy. Guardado al
        // registrar salía en desorden cuando un movimiento se anotaba con fecha anterior.
        BigDecimal saldo = find(accountId).getBalance();
        List<BankDtos.MovementResponse> out = new ArrayList<>();
        for (BankMovement m : movements.findByCompanyIdAndBankAccountIdOrderByMovementDateDescAndIdDesc(
                tenant.getCompanyId(), accountId)) {
            out.add(toMovement(m, saldo));
            saldo = saldo.subtract(m.getAmount());
        }
        return out;
    }

    /** El movimiento que deja otro documento. La partida la registra quien lo llama. */
    @Transactional
    public BankDtos.MovementResponse addMovement(Long accountId, BankDtos.MovementRequest req) {
        BankMovement m = registrar(apartar(accountId), req);
        return toMovement(m, m.getRunningBalance());
    }

    private BankMovement registrar(BankAccount account, BankDtos.MovementRequest req) {
        BigDecimal newBalance = account.getBalance().add(req.amount());

        BankMovement m = new BankMovement();
        m.setCompanyId(tenant.getCompanyId());
        m.setBankAccount(account);
        m.setAmount(req.amount());
        m.setMovementType(req.movementType());
        m.setDescription(req.description());
        m.setReference(req.reference());
        m.setMovementDate(req.movementDate() != null ? req.movementDate() : LocalDate.now());
        m.setRunningBalance(newBalance);
        m.setReconciled(Boolean.FALSE);
        m.setSaleId(req.saleId());
        BankMovement saved = movements.save(m);

        account.setBalance(newBalance);
        account.setBookBalance(newBalance);
        LocalDate ultimo = account.getLastMovementDate();
        if (ultimo == null || m.getMovementDate().isAfter(ultimo)) account.setLastMovementDate(m.getMovementDate());
        return saved;
    }

    /**
     * Cuánto se mueve en la cuenta por un cobro o un pago, que siempre van en la moneda
     * de la empresa. En una cuenta que usa otra hay que decirlo: antes un pago de
     * Q 780 le sacaba $ 780.
     */
    @Transactional
    public BigDecimal amountFor(Long accountId, BigDecimal monto, BigDecimal enLaCuenta) {
        BankAccount a = find(accountId);
        if (!monedaDeLaEmpresa().equals(a.getCurrency())) {
            return positivo(enLaCuenta, "La cuenta " + nombre(a) + " está en " + a.getCurrency()
                    + ": indica cuánto se movió en esa moneda.");
        }
        if (enLaCuenta != null && redondo(enLaCuenta).compareTo(redondo(monto)) != 0) {
            throw new IllegalStateException("En " + nombre(a) + " se mueve lo mismo que el monto: las dos cantidades están en "
                    + a.getCurrency() + ".");
        }
        return monto;
    }

    /** La moneda, solo si no es la de la empresa. */
    public String foreignCurrency(String moneda) {
        return monedaDeLaEmpresa().equals(moneda) ? null : moneda;
    }

    /** Lo que se anota a mano: si entra o sale, cómo se llama si no le ponen concepto y con qué plantilla se asienta. */
    private record Clase(boolean entra, String concepto, PostingCase plantilla) {}

    private static final Map<String, Clase> CLASES = Map.of(
            BankMovement.COMISION, new Clase(false, "Comisión del banco", PostingCase.BANCO_COMISION),
            BankMovement.INTERES, new Clase(true, "Interés del banco", PostingCase.BANCO_INTERES),
            BankMovement.CARGO, new Clase(false, "Cargo del banco", null),
            BankMovement.ABONO, new Clase(true, "Abono del banco", null));

    /**
     * Lo que el banco cobró o pagó por su cuenta, con su partida. Sin esto, una
     * comisión del estado de cuenta no se podía anotar y la conciliación no cuadraba.
     */
    @Transactional
    public BankDtos.MovementResponse recordEntry(Long accountId, BankDtos.EntryRequest req) {
        Clase clase = CLASES.get(req.kind());
        if (clase == null) throw new IllegalStateException("No existe el tipo de movimiento «" + req.kind() + "».");
        BigDecimal monto = positivo(req.amount(), "El monto tiene que ser mayor que cero.");
        LocalDate fecha = noFutura(req.movementDate(), "La fecha del movimiento no puede ser futura.");
        accounts.lockFor(tenant.getCompanyId(), List.of(accountId));
        BankAccount cuenta = activa(accountId);
        BigDecimal valor = enLibros(cuenta, monto, req.baseAmount(), "el movimiento");
        Long banco = cuentaContable(cuenta);
        if (clase.plantilla() == null && req.contraAccountId() == null) {
            throw new IllegalStateException("Elige la cuenta contable de la contrapartida.");
        }
        if (clase.plantilla() == null && banco.equals(req.contraAccountId())) {
            throw new IllegalStateException("Esa es la cuenta contable del propio banco: elige otra para la contrapartida.");
        }

        String concepto = texto(req.description(), clase.concepto());
        String ref = texto(req.reference(), null);
        BankMovement m = registrar(cuenta, new BankDtos.MovementRequest(
                clase.entra() ? monto : monto.negate(), req.kind(), concepto, ref, fecha));
        String titulo = concepto + " · " + nombre(cuenta);
        if (clase.plantilla() != null) {
            posting.postCase(clase.plantilla(), "bank_movement", m.getId(), fecha, titulo, ref, nombre(cuenta),
                    Map.of("monto", valor), banco, null);
        } else {
            posting.post("bank_movement", m.getId(), fecha, titulo, ref, List.of(
                    new PostingService.Line(null, clase.entra() ? banco : req.contraAccountId(), valor, BigDecimal.ZERO, concepto, null),
                    new PostingService.Line(null, clase.entra() ? req.contraAccountId() : banco, BigDecimal.ZERO, valor, concepto, null)));
        }
        return toMovement(m, m.getRunningBalance());
    }

    // ── Transferencias ────────────────────────────────────────────────────

    /**
     * Pasa dinero entre dos cuentas de la empresa: sale de una, entra en la otra y
     * queda su partida, todo junto o nada. Antes la pantalla mandaba dos movimientos
     * por separado, y si el segundo fallaba el dinero salía y no llegaba.
     */
    @Transactional
    public BankDtos.TransferResponse transfer(BankDtos.TransferRequest req) {
        if (req.fromAccountId().equals(req.toAccountId())) {
            throw new IllegalStateException("Elige dos cuentas distintas.");
        }
        BigDecimal sale = positivo(req.amount(), "El monto tiene que ser mayor que cero.");
        LocalDate fecha = noFutura(req.transferDate(), "La fecha de la transferencia no puede ser futura.");
        accounts.lockFor(tenant.getCompanyId(), List.of(req.fromAccountId(), req.toAccountId()));
        BankAccount origen = activa(req.fromAccountId());
        BankAccount destino = activa(req.toAccountId());

        boolean mismaMoneda = origen.getCurrency().equals(destino.getCurrency());
        if (mismaMoneda && req.receivedAmount() != null && redondo(req.receivedAmount()).compareTo(sale) != 0) {
            throw new IllegalStateException("Entre dos cuentas de la misma moneda entra lo mismo que sale.");
        }
        BigDecimal entra = mismaMoneda ? sale : positivo(req.receivedAmount(), "Las cuentas son de distinta moneda: indica cuánto entró en "
                + nombre(destino) + " (" + destino.getCurrency() + ").");
        if (origen.getBalance().compareTo(sale) < 0 && !Boolean.TRUE.equals(req.allowNegative())) {
            throw new IllegalStateException("El saldo de " + nombre(origen) + " no alcanza: tiene "
                    + dinero(origen.getBalance(), origen.getCurrency()) + ".");
        }

        String ref = sequences.next("TRF", "A");
        String concepto = texto(req.description(), "Transferencia entre cuentas");
        BankMovement salida = registrar(origen, new BankDtos.MovementRequest(
                sale.negate(), BankMovement.TRANSFERENCIA, concepto, ref, fecha));
        BankMovement entrada = registrar(destino, new BankDtos.MovementRequest(
                entra, BankMovement.TRANSFERENCIA, concepto, ref, fecha));

        JournalEntry partida = contabilizar(req, origen, destino, salida, entra, concepto, ref);
        return new BankDtos.TransferResponse(ref, fecha, partida == null ? null : partida.getId(),
                List.of(toMovement(salida, salida.getRunningBalance()), toMovement(entrada, entrada.getRunningBalance())));
    }

    /** Débito a la cuenta contable del destino, crédito a la del origen, en la moneda de la empresa. */
    private JournalEntry contabilizar(BankDtos.TransferRequest req, BankAccount origen, BankAccount destino,
                                      BankMovement salida, BigDecimal entra, String concepto, String ref) {
        Long abona = cuentaContable(origen);
        Long carga = cuentaContable(destino);
        if (abona.equals(carga)) return null;

        String base = monedaDeLaEmpresa();
        BigDecimal valor = base.equals(origen.getCurrency()) ? salida.getAmount().negate()
                : base.equals(destino.getCurrency()) ? entra
                : positivo(req.baseAmount(), "Ninguna de las dos cuentas está en " + base + ": indica cuánto vale la transferencia en " + base + ".");
        return posting.post("bank_transfer", salida.getId(), salida.getMovementDate(),
                "Transferencia de " + nombre(origen) + " a " + nombre(destino) + " · " + concepto, ref, List.of(
                        new PostingService.Line(null, carga, valor, BigDecimal.ZERO, concepto, null),
                        new PostingService.Line(null, abona, BigDecimal.ZERO, valor, concepto, null)));
    }

    /**
     * La cuenta contable de una cuenta bancaria. Si no tiene, la de la clave
     * posting.bank; si tampoco hay, se detiene: contabilizarla en otra parte
     * descuadra la conciliación sin que nadie lo note.
     */
    @Transactional
    public Long glAccountFor(Long bankAccountId) {
        return cuentaContable(find(bankAccountId));
    }

    private Long cuentaContable(BankAccount a) {
        if (a.getGlAccount() != null) return a.getGlAccount().getId();
        return posting.accountIdForKey("posting.bank").orElseThrow(() -> new IllegalStateException(
                "La cuenta bancaria " + nombre(a) + " no tiene cuenta contable asignada. Asígnala en Bancos y Cuentas."));
    }

    // ── Conciliaciones ────────────────────────────────────────────────────
    @Transactional
    public List<BankDtos.ReconcileResponse> listReconciliations(Long accountId) {
        find(accountId);
        return reconciliations.findByCompanyIdAndBankAccountIdOrderByStatementDateDescAndIdDesc(tenant.getCompanyId(), accountId)
                .stream().map(BankService::toReconcile).toList();
    }

    /**
     * Compara el estado de cuenta con lo que había en libros ESE día: lo registrado
     * después no tiene por qué salir en él. Si cuadra, todo lo de la cuenta hasta esa
     * fecha queda conciliado.
     */
    @Transactional
    public BankDtos.ReconcileResponse reconcile(Long accountId, BankDtos.ReconcileRequest req) {
        BankAccount account = apartar(accountId);
        Long companyId = tenant.getCompanyId();
        BigDecimal banco = redondo(req.bankBalance());
        BigDecimal book = account.getBalance().subtract(movements.sumAfter(companyId, accountId, req.statementDate()));
        BigDecimal difference = banco.subtract(book);
        boolean cuadra = difference.signum() == 0;

        BankReconciliation r = new BankReconciliation();
        r.setCompanyId(tenant.getCompanyId());
        r.setBankAccount(account);
        r.setStatementDate(req.statementDate());
        r.setBookBalance(book);
        r.setBankBalance(banco);
        r.setDifference(difference);
        r.setNotes(req.notes());
        r.setStatus(cuadra ? "reconciled" : "open");
        if (cuadra) movements.reconcileUntil(companyId, accountId, req.statementDate());
        return toReconcile(reconciliations.save(r));
    }

    private void apply(BankAccount a, BankDtos.AccountRequest req) {
        a.setAccountCode(req.accountCode());
        a.setBankName(req.bankName());
        a.setAccountType(req.accountType());
        a.setCurrency(moneda(req));
        a.setAccountNumber(req.accountNumber());
        a.setAlias(req.alias());
        a.setStatus(estado(req.status()));
        a.setOpenedDate(req.openedDate());
        Account contable = req.glAccountId() == null ? null
                : glAccounts.findByIdAndCompanyId(req.glAccountId(), tenant.getCompanyId()).orElseThrow(
                        () -> new ResourceNotFoundException("Cuenta contable " + req.glAccountId() + " no encontrada"));
        // Un banco activo contabiliza sus cobros en esa cuenta.
        if (contable != null && ACTIVA.equals(a.getStatus())) {
            AccountStatusRules.exigirHabilitada(contable);
            if (Boolean.FALSE.equals(contable.getAllowsEntries())) {
                throw new IllegalStateException("La cuenta " + contable.getCode() + " · " + contable.getName()
                        + " agrupa a otras y no recibe partidas. Elige una cuenta de detalle.");
            }
        }
        a.setGlAccount(contable);
        recibir(a, req);
    }

    /**
     * Si a esta cuenta entran la tarjeta o las transferencias de las ventas. Solo una por
     * medio: marcarla aquí se lo quita a la que lo tenía. Sin decirlo queda como estaba.
     */
    private void recibir(BankAccount a, BankDtos.AccountRequest req) {
        boolean tarjeta = req.receivesCard() == null ? a.isReceivesCard() : req.receivesCard();
        boolean transferencia = req.receivesTransfer() == null ? a.isReceivesTransfer() : req.receivesTransfer();
        if (!ACTIVA.equals(a.getStatus())) {   // una inactiva ya no recibe nada
            tarjeta = false;
            transferencia = false;
        }
        if ((tarjeta || transferencia) && !monedaDeLaEmpresa().equals(a.getCurrency())) {
            throw new IllegalStateException("Las ventas se cobran en " + monedaDeLaEmpresa() + " y " + nombre(a) + " está en "
                    + a.getCurrency() + ": elige una cuenta en " + monedaDeLaEmpresa() + ".");
        }
        Long yo = a.getId() == null ? -1L : a.getId();
        if (tarjeta) accounts.clearCard(tenant.getCompanyId(), yo);
        if (transferencia) accounts.clearTransfer(tenant.getCompanyId(), yo);
        a.setReceivesCard(tarjeta);
        a.setReceivesTransfer(transferencia);
    }

    private static final String ACTIVA = "active";
    private static final String INACTIVA = "inactive";

    /**
     * La pantalla mandaba «activa», y con ese nombre la cuenta no salía al cobrar ni
     * al pagar, que solo buscan «active». Aquí queda siempre con el mismo.
     */
    static String estado(String pedido) {
        return pedido != null && pedido.trim().toLowerCase(Locale.ROOT).startsWith("inact") ? INACTIVA : ACTIVA;
    }

    private static String moneda(BankDtos.AccountRequest req) {
        return req.currency() != null ? req.currency() : "GTQ";
    }

    private void exigirCodigoLibre(String codigo) {
        if (accounts.existsByCompanyIdAndAccountCode(tenant.getCompanyId(), codigo)) {
            throw new IllegalStateException("Ya hay una cuenta bancaria con el número " + codigo + ".");
        }
    }

    private BankAccount activa(Long id) {
        BankAccount a = find(id);
        if (INACTIVA.equals(estado(a.getStatus()))) {
            throw new IllegalStateException("La cuenta " + nombre(a) + " está inactiva.");
        }
        return a;
    }

    /** La cuenta, apartada hasta el final de la operación porque se le va a cambiar el saldo. */
    private BankAccount apartar(Long id) {
        accounts.lockFor(tenant.getCompanyId(), List.of(id));
        return find(id);
    }

    private BankReconciliation ultima(Long accountId) {
        return reconciliations.findByCompanyIdAndBankAccountIdOrderByStatementDateDescAndIdDesc(tenant.getCompanyId(), accountId)
                .stream().findFirst().orElse(null);
    }

    private static String nombre(BankAccount a) {
        return a.getAlias() != null && !a.getAlias().isBlank() ? a.getAlias() : a.getAccountCode();
    }

    private String monedaDeLaEmpresa() {
        return companies.findById(tenant.getCompanyId()).map(Company::getBaseCurrency).orElse("GTQ");
    }

    /** Cuánto vale en la moneda de la empresa, que es la del libro. Si la cuenta usa otra, hay que decirlo. */
    private BigDecimal enLibros(BankAccount a, BigDecimal monto, BigDecimal equivale, String que) {
        String base = monedaDeLaEmpresa();
        return base.equals(a.getCurrency()) ? monto
                : positivo(equivale, "La cuenta " + nombre(a) + " está en " + a.getCurrency() + ": indica cuánto vale " + que + " en " + base + ".");
    }

    private static LocalDate noFutura(LocalDate fecha, String mensaje) {
        LocalDate hoy = LocalDate.now();
        if (fecha != null && fecha.isAfter(hoy)) throw new IllegalStateException(mensaje);
        return fecha != null ? fecha : hoy;
    }

    private static String texto(String escrito, String siFalta) {
        return escrito != null && !escrito.isBlank() ? escrito.trim() : siFalta;
    }

    private static BigDecimal redondo(BigDecimal v) {
        return (v != null ? v : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal positivo(BigDecimal v, String mensaje) {
        BigDecimal r = redondo(v);
        if (r.signum() <= 0) throw new IllegalStateException(mensaje);
        return r;
    }

    private static String dinero(BigDecimal v, String moneda) {
        return ("GTQ".equals(moneda) ? "Q" : moneda) + " " + String.format(Locale.US, "%,.2f", v);
    }

    private BankAccount find(Long id) {
        return accounts.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cuenta bancaria " + id + " no encontrada"));
    }

    private static BankDtos.AccountResponse toAccount(BankAccount a, BankReconciliation ultima) {
        return new BankDtos.AccountResponse(a.getId(), a.getAccountCode(), a.getBankName(), a.getAccountType(),
                a.getCurrency(), a.getAccountNumber(), a.getAlias(), a.getBalance(), a.getBalance(),
                a.getStatus(), a.getOpenedDate(), a.getLastMovementDate(),
                a.getGlAccount() != null ? a.getGlAccount().getId() : null,
                ultima != null ? ultima.getStatementDate() : null,
                ultima != null ? ultima.getBankBalance() : null,
                ultima != null ? ultima.getDifference() : null,
                a.isReceivesCard(), a.isReceivesTransfer());
    }

    private static BankDtos.MovementResponse toMovement(BankMovement m, BigDecimal saldo) {
        return new BankDtos.MovementResponse(m.getId(),
                m.getBankAccount() != null ? m.getBankAccount().getId() : null,
                m.getMovementDate(), m.getDescription(), m.getReference(), m.getMovementType(),
                m.getAmount(), saldo, m.getReconciled());
    }

    private static BankDtos.ReconcileResponse toReconcile(BankReconciliation r) {
        return new BankDtos.ReconcileResponse(r.getId(),
                r.getBankAccount() != null ? r.getBankAccount().getId() : null,
                r.getStatementDate(), r.getBookBalance(), r.getBankBalance(), r.getDifference(),
                r.getStatus(), r.getNotes());
    }
}
