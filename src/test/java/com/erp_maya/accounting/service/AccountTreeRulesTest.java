package com.erp_maya.accounting.service;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El plan de cuentas es un árbol completo: nivel N cuelga de uno de nivel N − 1. */
class AccountTreeRulesTest {

    @Test
    void unaDeNivelUnoEsRaiz() {
        assertNull(AccountTreeRules.validar(1, null, null));
        assertTrue(AccountTreeRules.validar(1, "1", 1).contains("raíz"));
    }

    @Test
    void noExisteUnNivelDosSinSuNivelUno() {
        String error = AccountTreeRules.validar(2, null, null);
        assertNotNull(error);
        assertTrue(error.contains("nivel 1"), error);
        assertNotNull(AccountTreeRules.validar(4, null, null));
    }

    @Test
    void cuelgaDeLaDelNivelAnteriorNoDeOtra() {
        assertNull(AccountTreeRules.validar(2, "1", 1));
        assertNull(AccountTreeRules.validar(4, "1101", 3));
        // Saltarse un nivel (4 bajo 2) o colgar de una del mismo nivel no vale.
        assertTrue(AccountTreeRules.validar(4, "11", 2).contains("nivel 3"));
        assertNotNull(AccountTreeRules.validar(3, "1102", 3));
        assertNotNull(AccountTreeRules.validar(3, "X", null));
    }

    @Test
    void elNivelTieneQueSerValido() {
        assertNotNull(AccountTreeRules.validar(null, null, null));
        assertNotNull(AccountTreeRules.validar(0, null, null));
        assertNotNull(AccountTreeRules.validar(AccountTreeRules.NIVEL_MAXIMO + 1, "1", AccountTreeRules.NIVEL_MAXIMO));
    }

    /**
     * El catálogo mínimo que se siembra a una empresa nueva es un árbol
     * completo: cada cuenta de detalle y cada grupo tiene su padre del nivel
     * anterior entre los grupos sembrados.
     */
    @Test
    void elCatalogoMinimoEsUnArbolCompleto() {
        Map<String, Integer> nivelPorCodigo = new HashMap<>();
        DefaultPostingTemplates.GROUPS.forEach(g -> nivelPorCodigo.put(g.code(), g.level()));

        for (var g : DefaultPostingTemplates.GROUPS) {
            String padre = DefaultPostingTemplates.parentCode(g.code());
            Integer nivelPadre = padre != null ? nivelPorCodigo.get(padre) : null;
            assertNull(AccountTreeRules.validar(g.level(), padre, nivelPadre), "grupo " + g.code());
            if (padre != null) assertTrue(nivelPorCodigo.containsKey(padre), "falta el grupo " + padre);
        }
        for (var a : DefaultPostingTemplates.ACCOUNTS) {
            String padre = DefaultPostingTemplates.parentCode(a.code());
            assertNull(AccountTreeRules.validar(DefaultPostingTemplates.DETAIL_LEVEL, padre, nivelPorCodigo.get(padre)),
                    "cuenta " + a.code());
        }
        // Un grupo tiene el saldo normal de su clase (1 Activo débito, 2 Pasivo crédito…).
        Map<String, String> saldoPorCodigo = new HashMap<>();
        DefaultPostingTemplates.GROUPS.forEach(g -> saldoPorCodigo.put(g.code(), g.normalBalance()));
        for (var a : DefaultPostingTemplates.ACCOUNTS) {
            // La depreciación acumulada resta del activo: es su única cuenta de crédito.
            String esperado = a.code().startsWith("1202") ? "credit" : saldoPorCodigo.get(a.code().substring(0, 1));
            assertEquals(esperado, a.normalBalance(), "saldo de " + a.code());
        }
    }

    /**
     * Las migraciones 098, 119, 140, 142 y 143 crean para las empresas que ya existen los mismos
     * grupos que Java siembra a las nuevas, y solo bajo las cuentas del catálogo mínimo.
     */
    @Test
    void lasMigracionesCreanLosMismosGruposQueJava() throws IOException {
        String sql = migracion("098_account_tree.sql") + migracion("119_period_closing.sql")
                + migracion("140_bank_entries.sql") + migracion("142_payroll_and_asset_entries.sql")
                + migracion("143_around_the_invoice.sql");
        // Desde la 140 anteponen la clave de la cuenta que necesita ese grupo, y repiten los que comparten.
        Pattern fila = Pattern.compile("\\((?:'posting\\.[a-z_]+',\\s*)?'(\\d+)',\\s*'([^']+)',\\s*'(debit|credit)',\\s*(\\d)[,)]");
        Set<String> enSql = new HashSet<>();
        Matcher m = fila.matcher(sql);
        while (m.find()) enSql.add(String.join("|", m.group(1), m.group(2), m.group(3), m.group(4)));

        List<String> enJava = DefaultPostingTemplates.GROUPS.stream()
                .map(g -> String.join("|", g.code(), g.name(), g.normalBalance(), String.valueOf(g.level())))
                .toList();
        assertEquals(enJava.stream().sorted().toList(), enSql.stream().sorted().toList());

        // Las de la 125 toman el primer código libre de cada empresa: ahí se reconocen por su clave.
        String nuevas = migracion("125_inventory_accounting.sql");
        for (var a : DefaultPostingTemplates.ACCOUNTS) {
            assertTrue(sql.contains("'" + a.code() + "'")
                            || nuevas.contains("'" + a.postingKey() + "'") && nuevas.contains("'" + a.name() + "'"),
                    "ninguna migración considera la cuenta " + a.code());
        }
    }

    private static String migracion(String archivo) throws IOException {
        try (InputStream in = AccountTreeRulesTest.class.getResourceAsStream("/db/changelog/changes/" + archivo)) {
            assertNotNull(in, "no se encontró la migración " + archivo);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
