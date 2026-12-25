package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

    private List<String> codigos(Account respaldo, Long... conocidas) {
        return CashAccountService.of(catalogo, respaldo, Set.of(conocidas)).stream().map(Account::getCode).toList();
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
