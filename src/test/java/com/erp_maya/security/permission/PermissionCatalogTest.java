package com.erp_maya.security.permission;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionCatalogTest {

    // ── Cobertura: ningún endpoint sin regla ──

    private static final Pattern CONTROLLER = Pattern.compile("@Controller(?:\\(\\s*\"([^\"]*)\"\\s*\\))?");
    private static final Pattern METODO = Pattern.compile("@(Get|Post|Put|Patch|Delete)\\b(?:\\(([^)]*)\\))?");
    private static final Pattern RUTA_DIRECTA = Pattern.compile("^\\s*\"([^\"]*)\"");
    private static final Pattern RUTA_NOMBRADA = Pattern.compile("(?:value|uri)\\s*=\\s*\"([^\"]*)\"");

    /** "GET /api/x/1": cada endpoint de los controladores, con {variables} cambiadas por 1. */
    static List<String> endpoints() throws IOException {
        List<String> out = new ArrayList<>();
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String src = Files.readString(f);
                Matcher c = CONTROLLER.matcher(src);
                if (!c.find()) continue;
                String base = c.group(1) == null ? "" : c.group(1);
                Matcher m = METODO.matcher(src);
                while (m.find()) {
                    String sub = "";
                    String args = m.group(2);
                    if (args != null) {
                        Matcher d = RUTA_DIRECTA.matcher(args);
                        Matcher n = RUTA_NOMBRADA.matcher(args);
                        if (d.find()) sub = d.group(1);
                        else if (n.find()) sub = n.group(1);
                    }
                    String path = (base + sub).replaceAll("\\{\\?[^}]*}", "").replaceAll("\\{[^}]*}", "1");
                    if (path.startsWith("/api")) out.add(m.group(1).toUpperCase() + " " + path);
                }
            }
        }
        return out;
    }

    @Test
    void todosLosEndpointsTienenRegla() throws IOException {
        List<String> eps = endpoints();
        assertTrue(eps.size() > 400, "la lectura de controladores no encontró los endpoints: " + eps.size());
        List<String> sinRegla = eps.stream().filter(e -> {
            String[] p = e.split(" ", 2);
            return PermissionCatalog.requirementFor(p[0], p[1]).kind() == Requirement.Kind.UNMAPPED;
        }).toList();
        assertTrue(sinRegla.isEmpty(), "Endpoints sin regla en PermissionCatalog: " + sinRegla);
    }

    @Test
    void lasClavesDeLasReglasExistenEnElMenu() {
        Set<String> desconocidas = new HashSet<>(PermissionCatalog.clavesUsadas());
        desconocidas.removeAll(PermissionCatalog.KEYS.keySet());
        assertTrue(desconocidas.isEmpty(), "Claves que no están en PERM_SECTIONS: " + desconocidas);
    }

    // ── Acción según el método ──

    private static List<String> pide(String metodo, String path) {
        return PermissionCatalog.requirementFor(metodo, path).anyOf();
    }

    @Test
    void laAccionSaleDelMetodo() {
        assertEquals("quotes|crear", pide("POST", "/api/quotes").get(0));
        assertEquals("quotes|editar", pide("POST", "/api/quotes/5/notes").get(0));
        assertEquals("quotes|editar", pide("PUT", "/api/quotes/5").get(0));
        assertEquals("clients|eliminar", pide("DELETE", "/api/clients/3").get(0));
        assertEquals("clients|ver", pide("GET", "/api/clients?search=ana").get(0));
    }

    @Test
    void unPostQueSoloCalculaEsVer() {
        assertEquals("quotes|ver", pide("POST", "/api/quotes/client-prices/preview").get(0));
        assertEquals("purchases|ver", pide("POST", "/api/purchase-invoices/register/preview").get(0));
        // …salvo que la regla diga otra cosa: este trae el catálogo del proveedor.
        assertEquals("maintenance|crear", pide("POST", "/api/catalog-imports/preview").get(0));
    }

    @Test
    void ganaLaReglaMasEspecifica() {
        assertEquals(List.of("billing|eliminar"), pide("POST", "/api/sales/9/void"));
        assertEquals(List.of("accounting|editar"), pide("POST", "/api/journal-entries/9/reverse"));
        assertEquals(List.of("config|editar"), pide("POST", "/api/company/mail-settings/test"));
        assertEquals(List.of("config|ver", "billing|ver"), pide("GET", "/api/company/fel-settings"));
        assertEquals("bankrec|crear", pide("POST", "/api/bank-accounts/1/reconciliations").get(0));
        assertEquals("banks|editar", pide("POST", "/api/bank-accounts/1/movements").get(0));
        assertEquals("financials|ver", pide("GET", "/api/accounting/balance-sheet").get(0));
    }

    @Test
    void reglasLibresYDelegadas() {
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("GET", "/api/company").kind());
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("GET", "/api/company/ai-limit").kind());
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("GET", "/api/products/5").kind());
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("POST", "/api/auth/login").kind());
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("GET", "/api/auth/company").kind());
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("POST", "/api/auth/password-reset").kind());
        assertEquals(List.of("users|editar"), pide("POST", "/api/users/5/password-reset"));
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("POST", "/api/audit-log").kind());
        assertEquals(Requirement.Kind.FREE, PermissionCatalog.requirementFor("POST", "/api/exports/pdf").kind());
        assertEquals(Requirement.Kind.DELEGATED, PermissionCatalog.requirementFor("GET", "/api/salud/patients").kind());
        assertEquals(List.of("audit|ver"), pide("GET", "/api/audit-log"));
        assertEquals(Requirement.Kind.UNMAPPED, PermissionCatalog.requirementFor("GET", "/api/nada").kind());
    }

    // ── Roles reales (los puntos de partida de Usuarios y roles) ──

    private static Set<String> rol(List<String> total, List<String> ver) {
        Set<String> p = new HashSet<>();
        total.forEach(k -> PermissionCatalog.ACTIONS.forEach(a -> p.add(k + "|" + a)));
        ver.forEach(k -> p.add(k + "|ver"));
        return p;
    }

    private static final Set<String> CAJERO = rol(List.of("pos", "cash", "returns"), List.of("billing", "fel", "clients"));
    private static final Set<String> CONTADOR = rol(
            List.of("accounting", "postingtemplates", "costcenters", "presupuestos", "ledger", "financials", "banks", "bankrec"),
            List.of("reports", "billing", "cxc", "cxp", "fixedassets"));

    private static boolean puede(Set<String> perms, String metodo, String path) {
        return PermissionGuard.decide(metodo, path, perms).allowed();
    }

    @Test
    void elCajeroVendeYRegistraClientesPeroNoAnulaNiTocaElCatalogo() {
        assertTrue(puede(CAJERO, "GET", "/api/products"));
        assertTrue(puede(CAJERO, "GET", "/api/clients?search=91169313"));
        assertTrue(puede(CAJERO, "POST", "/api/clients"));          // cliente nuevo al cobrar
        assertTrue(puede(CAJERO, "POST", "/api/sales"));
        assertTrue(puede(CAJERO, "POST", "/api/cash-registers/open"));
        assertTrue(puede(CAJERO, "PUT", "/api/cash-registers/7/close"));
        assertTrue(puede(CAJERO, "POST", "/api/fel/certify"));
        assertTrue(puede(CAJERO, "GET", "/api/fel/receptor?nit=91169313"));
        assertTrue(puede(CAJERO, "POST", "/api/promotions/apply"));
        assertTrue(puede(CAJERO, "POST", "/api/credit-notes"));

        assertFalse(puede(CAJERO, "POST", "/api/sales/9/void"));
        assertFalse(puede(CAJERO, "PUT", "/api/products/3"));
        assertFalse(puede(CAJERO, "POST", "/api/users"));
        assertFalse(puede(CAJERO, "GET", "/api/roles"));
        assertFalse(puede(CAJERO, "GET", "/api/journal-entries"));
        assertFalse(puede(CAJERO, "GET", "/api/payroll-periods"));
        assertFalse(puede(CAJERO, "PUT", "/api/settings/tax_rate"));
        assertFalse(puede(CAJERO, "POST", "/api/purchase-invoices/register"));
    }

    @Test
    void elContadorLlevaLaContabilidadYConsultaVentasSinVender() {
        assertTrue(puede(CONTADOR, "POST", "/api/journal-entries"));
        assertTrue(puede(CONTADOR, "GET", "/api/accounting/balance-sheet"));
        assertTrue(puede(CONTADOR, "POST", "/api/bank-accounts/1/reconciliations"));
        assertTrue(puede(CONTADOR, "GET", "/api/accounts"));
        assertTrue(puede(CONTADOR, "GET", "/api/sales"));

        assertFalse(puede(CONTADOR, "POST", "/api/sales"));
        assertFalse(puede(CONTADOR, "POST", "/api/clients"));
        assertFalse(puede(CONTADOR, "DELETE", "/api/fixed-assets/1"));
    }

    @Test
    void elAdministradorPasaHastaSinRegla() {
        assertTrue(puede(Set.of("*"), "POST", "/api/sales/9/void"));
        assertTrue(puede(Set.of("*"), "GET", "/api/nada"));
        assertFalse(puede(CAJERO, "GET", "/api/nada"));
    }

    @Test
    void elCatalogoVaPorSeccionesEnElOrdenDelMenu() {
        List<String> secciones = PermissionCatalog.SECTIONS.stream().map(PermissionCatalog.Section::code).toList();
        assertEquals(List.of("operacion", "inventario", "analisis", "crm", "salud", "contabilidad", "administracion"),
                secciones);
        PermissionCatalog.Item primero = PermissionCatalog.SECTIONS.get(0).items().get(0);
        assertEquals("dashboard", primero.key());
        assertTrue(primero.exempt(), "el Dashboard se ve sin permiso");
        // KEYS sale de las secciones, en el mismo orden y sin el exento.
        List<String> enOrden = PermissionCatalog.SECTIONS.stream()
                .flatMap(s -> s.items().stream()).filter(i -> !i.exempt()).map(PermissionCatalog.Item::key).toList();
        assertEquals(enOrden, List.copyOf(PermissionCatalog.KEYS.keySet()));
        assertEquals(42, enOrden.size());
        assertEquals("Punto de venta", PermissionCatalog.KEYS.get("pos"));
    }

    @Test
    void laConsolaRecibeElNombreDeCadaPermiso() {
        assertEquals("Facturación · eliminar", PermissionDenialStore.etiqueta("billing|eliminar"));
        assertEquals("otra · ver", PermissionDenialStore.etiqueta("otra|ver"));
    }

    @Test
    void elMensajeNombraLaPantallaDuena() {
        Requirement r = PermissionCatalog.requirementFor("POST", "/api/sales/9/void");
        assertEquals("No tienes permiso para eliminar o anular en Facturación. Pídeselo al administrador de tu empresa.",
                PermissionGuard.message(r));
        assertTrue(PermissionGuard.message(PermissionCatalog.requirementFor("GET", "/api/nada")).contains("Stackline"));
    }
}
