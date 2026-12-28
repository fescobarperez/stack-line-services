package com.erp_maya.accounting.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.bank.domain.BankAccount;
import com.erp_maya.bank.repository.BankAccountRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CashAccountServiceTest {

    private static Account cuenta(long id, String codigo, Account padre, boolean detalle) {
        Account a = new Account();
        a.setId(id);
        a.setCode(codigo);
        a.setParent(padre);
        a.setAllowsEntries(detalle);
        a.setNormalBalance("debit");
        a.setActive(true);
        return a;
    }

    private final Account corriente = cuenta(1, "11", null, false);
    private final Account efectivo = cuenta(2, "1101", corriente, false);
    private final Account caja = cuenta(3, "110101", efectivo, true);
    private final Account bancos = cuenta(4, "110102", efectivo, true);
    private final Account sucursales = cuenta(5, "110105", efectivo, false);
    private final Account cajaNorte = cuenta(6, "11010501", sucursales, true);
    private final Account inventarios = cuenta(7, "1103", corriente, false);
    private final Account inventario = cuenta(8, "110301", inventarios, true);
    private final List<Account> catalogo = List.of(corriente, efectivo, caja, bancos, sucursales, cajaNorte, inventarios, inventario);

    private List<String> codigos(Account respaldo) { return codigos(respaldo, null); }

    private List<String> codigos(Account respaldo, Long laCaja, Long... deBanco) {
        return CashAccountService.of(catalogo, respaldo, laCaja, Set.of(deBanco)).stream().map(Account::getCode).toList();
    }

    @Test
    void soloLasDelGrupoDeCajaConSusSubgrupos() {
        assertEquals(List.of("110101", "110102", "11010501"), codigos(caja));
    }

    @Test
    void laDeLaPlantillaVaPrimero() {
        assertEquals(List.of("110102", "110101", "11010501"), codigos(bancos));
    }

    @Test
    void unaPlantillaEnUnSubgrupoNoEscondeLaCajaPrincipal() {
        assertEquals(List.of("11010501"), codigos(cajaNorte));
        assertEquals(List.of("11010501", "110101", "110102"), codigos(cajaNorte, 3L));
        assertEquals(List.of("110101", "110102", "11010501"), codigos(null, 3L));
    }

    /** Por aquí solo se haría la partida: el movimiento no quedaría en Bancos y Cuentas. */
    @Test
    void lasDeUnBancoNoSonCaja() {
        assertEquals(List.of("110101", "11010501"), codigos(caja, 3L, 4L));
        assertEquals(List.of("110101", "11010501", "110301"), codigos(null, null, 4L));
        // Si la plantilla usa la de bancos, es la que se usaría sin elegir: se enseña.
        assertEquals(List.of("110102", "110101", "11010501"), codigos(bancos, 3L, 4L));
    }

    @Test
    void siSeMandaLaDeUnBancoDiceQueHacer() {
        BankAccount industrial = new BankAccount();
        industrial.setGlAccount(bancos);
        BankAccount sinCuenta = new BankAccount();
        catalogo.forEach(a -> { a.setCompanyId(LibroDePrueba.EMPRESA); a.setName("Cuenta " + a.getCode()); });
        PostingService partidas = new PostingService(null, null, null, null, null, LibroDePrueba.deLaEmpresa()) {
            @Override public Optional<JournalTemplate> templateFor(PostingCase caso) { return Optional.empty(); }
            @Override public Optional<Long> accountIdForKey(String clave) { return "posting.cash".equals(clave) ? Optional.of(3L) : Optional.empty(); }
        };
        CashAccountService servicio = new CashAccountService(
                LibroDePrueba.falso(AccountRepository.class, Map.of("findByCompanyIdOrderByCode", a -> catalogo,
                        "findById", a -> catalogo.stream().filter(c -> c.getId().equals(a[0])).findFirst())),
                LibroDePrueba.falso(BankAccountRepository.class, Map.of("findByCompanyId", a -> List.of(industrial, sinCuenta))),
                partidas, LibroDePrueba.deLaEmpresa());

        assertEquals(List.of("110101", "11010501"), servicio.list(PostingCase.CXC_COBRO).stream().map(Account::getCode).toList());
        servicio.require(PostingCase.CXC_COBRO, 6L);
        servicio.require(PostingCase.CXC_COBRO, null);
        String banco = assertThrows(IllegalStateException.class, () -> servicio.require(PostingCase.CXC_COBRO, 4L)).getMessage();
        assertTrue(banco.contains("110102 · Cuenta 110102 es de un banco. Elige la cuenta bancaria"), banco);
        String otra = assertThrows(IllegalStateException.class, () -> servicio.require(PostingCase.CXC_COBRO, 8L)).getMessage();
        assertTrue(otra.contains("no es de caja"), otra);
    }

    @Test
    void niSuspendidasNiDeSaldoAcreedor() {
        caja.setActive(false);
        bancos.setNormalBalance("credit");
        assertEquals(List.of("11010501"), codigos(caja));
    }

    @Test
    void sinGrupoSoloEllaYSinPlantillaTodasLasDeudoras() {
        caja.setParent(null);
        assertEquals(List.of("110101"), codigos(caja));
        assertEquals(List.of("110101", "110102", "11010501", "110301"), codigos(null));
    }
}
