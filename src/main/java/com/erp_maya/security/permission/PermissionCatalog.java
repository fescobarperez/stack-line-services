package com.erp_maya.security.permission;

import io.micronaut.serde.annotation.Serdeable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Qué permiso del rol pide cada ruta de la API.
 *
 * Los permisos son "clave|acción" (Role.permissions): la clave es la opción
 * del menú y la acción ver, crear, editar o eliminar. Hasta ahora solo el
 * front los usaba, para esconder pantallas. Con este catálogo el backend
 * también los hace cumplir ({@link PermissionFilter}), y así ni una llamada
 * directa a la API ni TINO actuando con el token del usuario pueden hacer lo
 * que esa persona no puede hacer en pantalla.
 *
 * Cada regla tiene un patrón de ruta (prefijo; `*` = un segmento) y una clave
 * dueña. Gana la regla más específica (más segmentos, menos comodines). La
 * acción sale del método:
 * <ul>
 *   <li>GET → ver; PUT/PATCH → editar; DELETE → eliminar.</li>
 *   <li>POST → crear, o editar si va sobre un registro existente
 *       (/api/quotes/5/notes).</li>
 *   <li>Un POST que solo calcula (…/preview, …/calculate, …/evaluate) es ver.</li>
 * </ul>
 *
 * Varias pantallas comparten datos: el POS lee clientes y los registra al
 * cobrar, Proyectos crea ventas. Por eso una regla acepta, además de la
 * clave dueña, las de otras pantallas ({@code leen}, {@code crean},
 * {@code editan}, {@code eliminan}). Basta con UNO de los permisos aceptados.
 * Los datos de referencia (productos, categorías, sucursales, ajustes) los
 * lee cualquier usuario de la empresa ({@code lecturaLibre}): toda pantalla
 * los necesita y no son el riesgo.
 *
 * {@link #SECTIONS} es la fuente del catálogo: la matriz de permisos de
 * maya-ui lo lee de {@code GET /api/auth/permission-catalog}. El menú del
 * front (PERM_SECTIONS) debe tener las mismas claves. Toda ruta nueva
 * necesita regla: PermissionCatalogTest falla si un endpoint queda
 * sin ella, y en modo «aplicar» una ruta sin regla se niega.
 */
public final class PermissionCatalog {

    private PermissionCatalog() {}

    public static final List<String> ACTIONS = List.of("ver", "crear", "editar", "eliminar");

    /** Una opción del menú. {@code exempt}: visible siempre, sin permiso (solo el Dashboard). */
    @Serdeable
    public record Item(String key, String label, boolean exempt) {}

    /** Una sección del menú con sus opciones, en el orden en que se muestran. */
    @Serdeable
    public record Section(String code, String label, List<Item> items) {}

    /**
     * El catálogo de permisos: de aquí lo leen la matriz de Usuarios y roles
     * (maya-ui) y TINO. Una pantalla nueva entra aquí y en el menú del front.
     */
    public static final List<Section> SECTIONS = List.of(
            seccion("operacion", "Operación",
                    exento("dashboard", "Dashboard"),
                    item("pos", "Punto de venta"),
                    item("billing", "Facturación"),
                    item("fel", "FEL · SAT"),
                    item("returns", "Devoluciones"),
                    item("cash", "Caja y Cortes")),
            seccion("inventario", "Inventario",
                    item("inventory", "Productos y stock"),
                    item("rawmaterials", "Materia prima"),
                    item("variants", "Variantes"),
                    item("stockcount", "Conteo físico"),
                    item("uom", "Unidades de Medida"),
                    item("purchases", "Compras y OCs"),
                    item("transfers", "Transferencias")),
            seccion("analisis", "Análisis",
                    item("reports", "Reportería"),
                    item("quotes", "Cotizaciones"),
                    item("projects", "Proyectos"),
                    item("promotions", "Promociones"),
                    item("pricelists", "Listas de precios")),
            seccion("crm", "CRM",
                    item("clients", "Clientes"),
                    item("loyalty", "Fidelización"),
                    item("cxc", "Cuentas por Cobrar"),
                    item("cxp", "Cuentas por Pagar")),
            seccion("salud", "Salud",
                    item("patients", "Pacientes"),
                    item("clinical_record", "Expediente clínico"),
                    item("agenda", "Agenda"),
                    item("agenda_config", "Configuración de agenda"),
                    item("salud_billing", "Caja de la clínica"),
                    item("salud_supplies", "Insumos de la cita"),
                    item("salud_followup", "Seguimiento de controles"),
                    item("salud_reports", "Reportes de salud")),
            seccion("contabilidad", "Contabilidad",
                    item("accounting", "Contabilidad"),
                    item("postingtemplates", "Partidas automáticas"),
                    item("costcenters", "Centros de Costo"),
                    item("presupuestos", "Presupuestos"),
                    item("ledger", "Mayor General"),
                    item("financials", "Estados Financieros"),
                    item("banks", "Bancos y Cuentas"),
                    item("bankrec", "Conciliación Bancaria")),
            seccion("administracion", "Administración",
                    item("maintenance", "Mantenimientos"),
                    item("users", "Usuarios y roles"),
                    item("payroll", "Planilla"),
                    item("fixedassets", "Activos Fijos"),
                    item("audit", "Auditoría"),
                    item("config", "Configuración")));

    /** Claves de permiso y su nombre en el menú, en orden (sin el Dashboard, que es exento). */
    public static final Map<String, String> KEYS = claves(SECTIONS);

    /** Pantallas de Contabilidad que consultan el catálogo de cuentas y los períodos. */
    private static final String[] CONTABLES = {
            "accounting", "postingtemplates", "costcenters", "presupuestos",
            "ledger", "financials", "banks", "bankrec"};

    private static final List<Regla> REGLAS = List.of(
            // ── Fuera de alcance: otro filtro o el propio servicio decide ──
            libre("/api/auth"),            // login, activación y capacidades
            libre("/api/internal"),        // llave de servicio, no sale a internet
            libre("/api/platform"),        // consola de Stackline (PlatformAudienceFilter)
            libre("/api/dashboard"),       // exento en el front: sin él se entra a una pantalla vacía
            libre("/api/nav"),             // contadores del menú
            libre("/api/notifications"),
            libre("/api/me"),              // lo propio de quien pregunta: qué recorridos ya vio
            libre("/api/search"),          // búsqueda global
            libre("/api/agent"),           // el turno de TINO; lo que haga en el ERP se valida en cada llamada
            libre("/api/authorizations"),  // pedir y resolver: el servicio valida el nivel del aprobador
            delegada("/api/salud"),        // SaludAccess valida patients, agenda y clinical_record
            rutaLibre("POST", "/api/audit-log"),       // la app registra acciones del usuario
            rutaLibre("POST", "/api/exports/pdf"),     // maqueta lo que la pantalla ya mostró; no consulta datos
            rutaLibre("GET", "/api/company/ai-limit"), // el widget de TINO muestra el límite

            // ── Operación ──
            recurso("/api/sales", "pos")
                    .leen("billing", "returns", "cash", "reports", "cxc", "clients", "projects", "quotes")
                    .crean("projects|editar"),
            ruta("POST", "/api/sales/*/void", "billing|eliminar"),
            ruta("POST", "/api/sales/*/deliver", "billing|editar", "pos|editar"),
            ruta("POST", "/api/sales/*/send-email", "billing|editar", "pos|crear"),
            recurso("/api/pos", "pos"),    // lo que la caja busca: sin costos ni proveedores
            recurso("/api/cash-registers", "cash")
                    .leen("pos", "salud_billing", "billing", "reports")
                    .crean("pos", "salud_billing")
                    .editan("pos", "salud_billing"),
            recurso("/api/cash-points", "maintenance").lecturaLibre().administran("config"),
            recurso("/api/fel", "billing").leen("fel", "returns").crean("pos"),
            ruta("GET", "/api/fel/receptor",
                    "clients|ver", "pos|ver", "billing|ver", "quotes|ver", "returns|ver", "patients|ver", "config|ver"),
            recurso("/api/credit-notes", "returns").leen("billing").editan("billing"),

            // ── Inventario ──
            recurso("/api/products", "inventory").lecturaLibre()
                    .administran("rawmaterials")
                    .crean("purchases", "projects|editar")
                    .editan("purchases"),
            ruta("POST", "/api/products/proposals", "inventory|crear", "rawmaterials|crear", "quotes|crear"),
            // La carga crea y además cambia precios de los que ya existen: guardarla pide editar.
            recurso("/api/product-loads", "inventory"),
            ruta("DELETE", "/api/product-loads/*", "inventory|crear"),   // descarta una sin guardar
            recurso("/api/categories", "maintenance").lecturaLibre().administran("inventory", "rawmaterials"),
            recurso("/api/product-variants", "variants").lecturaLibre(),
            recurso("/api/product-templates", "maintenance").lecturaLibre(),
            recurso("/api/uom", "uom").lecturaLibre(),
            recurso("/api/stock", "inventory").lecturaLibre()
                    .crean("rawmaterials")
                    .editan("rawmaterials", "salud_supplies"),
            ruta("POST", "/api/stock/relocations", "inventory|crear", "transfers|crear"),
            ruta("POST", "/api/stock/alerts/whatsapp-test", "config|editar"),
            recurso("/api/stock-counts", "stockcount").leen("inventory"),
            recurso("/api/transfers", "transfers").leen("inventory"),
            recurso("/api/purchase-orders", "purchases").leen("cxp", "projects", "inventory"),
            recurso("/api/purchase-invoices", "purchases").leen("cxp").crean("cxp"),
            recurso("/api/suppliers", "maintenance").lecturaLibre()
                    .administran("purchases")
                    .crean("rawmaterials", "projects|editar")
                    .editan("rawmaterials"),
            recurso("/api/supplier-websites", "maintenance").leen("purchases", "inventory"),
            recurso("/api/catalog-imports", "maintenance").administran("inventory"),
            // Trae el catálogo del sitio del proveedor: no es un cálculo, aunque se llame preview.
            ruta("POST", "/api/catalog-imports/preview", "maintenance|crear", "inventory|crear"),
            recurso("/api/ingestion", "maintenance").leen("inventory"),

            // ── Análisis ──
            recurso("/api/reports", "reports"),
            recurso("/api/reports/project-profitability", "reports").leen("projects"),
            recurso("/api/quotes", "quotes").leen("projects", "clients", "reports").crean("projects"),
            recurso("/api/quotes/charge-categories", "maintenance").lecturaLibre().administran("quotes"),
            recurso("/api/quote-conditions", "quotes").lecturaLibre().administran("maintenance"),
            recurso("/api/projects", "projects").leen("quotes", "reports", "purchases"),
            // Las cuentas de banco solo para quien anota gastos, no para quien solo consulta proyectos.
            ruta("GET", "/api/projects/expense-accounts", "projects|crear", "projects|editar"),
            recurso("/api/promotions", "promotions").lecturaLibre().editan("pos|crear"),
            ruta("POST", "/api/promotions/apply", "pos|ver", "promotions|ver", "quotes|ver", "billing|ver"),
            recurso("/api/price-lists", "pricelists").leen("clients"),   // la ficha del cliente dice cuál tiene
            // Quitar un precio propio devuelve el producto al porcentaje de la lista: es editarla, no borrarla.
            ruta("DELETE", "/api/price-lists/*/prices/*", "pricelists|editar"),

            // ── CRM ──
            recurso("/api/clients", "clients")
                    .leen("pos", "billing", "returns", "quotes", "projects", "cxc", "loyalty", "reports",
                            "patients", "agenda", "salud_billing")
                    .crean("pos", "quotes", "projects", "patients"),
            recurso("/api/leads", "clients"),
            // La caja inscribe clientes; los puntos de la venta los mueve el
            // servidor. Ajustarlos a mano o cambiar las reglas es de Fidelización.
            recurso("/api/loyalty", "loyalty").leen("clients", "pos").crean("pos"),
            ruta("POST", "/api/loyalty/accounts/*/movements", "loyalty|crear", "loyalty|editar"),
            recurso("/api/payments", "cxc")
                    .leen("clients", "projects", "quotes", "billing", "pos")
                    .crean("clients|editar", "projects|editar", "quotes|editar"),
            ruta("POST", "/api/payments/*/printed",
                    "cxc|ver", "clients|ver", "projects|ver", "quotes|ver", "billing|ver", "pos|ver"),
            recurso("/api/receivables", "cxc").leen("clients", "reports"),
            recurso("/api/supplier-payments", "cxp").leen("purchases"),

            // ── Contabilidad ──
            recurso("/api/accounting", "accounting"),
            recurso("/api/accounting/balance-sheet", "financials").leen("accounting"),
            recurso("/api/accounting/income-statement", "financials").leen("accounting"),
            recurso("/api/accounting/trial-balance", "financials").leen("ledger", "accounting"),
            recurso("/api/accounting/ledger", "ledger").leen("financials", "accounting"),
            recurso("/api/accounting/journal-templates", "postingtemplates").leen("accounting"),
            recurso("/api/accounting/posting-rules", "postingtemplates").leen("accounting"),
            recurso("/api/accounting/use-cases", "postingtemplates").leen("accounting"),
            recurso("/api/accounts", "accounting").leen(CONTABLES).leen("cxc", "cxp", "payroll", "fixedassets"),
            recurso("/api/journal-entries", "accounting").leen("ledger", "financials", "bankrec"),
            // Deshace algo ya asentado: pide más que registrar.
            ruta("POST", "/api/journal-entries/*/reverse", "accounting|editar"),
            recurso("/api/accounting-periods", "accounting").leen(CONTABLES).leen("payroll", "fixedassets"),
            // Reabrir deja cambiar cifras ya presentadas: pide más que cerrar.
            ruta("PUT", "/api/accounting-periods/*/reopen", "accounting|eliminar"),
            recurso("/api/bank-accounts", "banks").leen("bankrec", "cxc", "cxp"),
            recurso("/api/bank-accounts/*/reconciliations", "bankrec").leen("banks"),
            recurso("/api/budgets", "presupuestos").leen("accounting"),
            recurso("/api/cost-centers", "costcenters").leen("accounting", "presupuestos", "payroll", "fixedassets", "projects"),

            // ── Administración ──
            recurso("/api/branches", "maintenance").lecturaLibre().administran("config"),
            recurso("/api/establishments", "config").lecturaLibre().administran("maintenance"),
            recurso("/api/company", "config").lecturaLibre(),
            recurso("/api/company/fel-settings", "config").leen("billing"),
            recurso("/api/company/mail-settings", "config"),
            recurso("/api/company/invoice-designs", "config"),
            ruta("POST", "/api/company/*/test", "config|editar"),
            recurso("/api/settings", "config").lecturaLibre().editan("loyalty", "fixedassets"),
            recurso("/api/uploads", "config").crean("config|editar"),
            recurso("/api/users", "users").lecturaLibre(),
            recurso("/api/roles", "users"),
            recurso("/api/audit-log", "audit"),
            recurso("/api/authorization-config", "config").lecturaLibre(),
            recurso("/api/employees", "payroll"),
            recurso("/api/payroll-periods", "payroll"),
            recurso("/api/fixed-assets", "fixedassets"));

    /** Lo que pide la ruta. Nunca null: sin regla devuelve UNMAPPED. */
    public static Requirement requirementFor(String method, String path) {
        String metodo = method == null ? "GET" : method.toUpperCase();
        String[] segs = segmentos(path);
        Regla mejor = null;
        int mejorPeso = -1;
        for (Regla r : REGLAS) {
            if (!r.aplica(metodo) || !r.coincide(segs)) continue;
            int peso = r.peso();
            if (peso > mejorPeso) {
                mejor = r;
                mejorPeso = peso;
            }
        }
        return mejor == null ? Requirement.unmapped() : mejor.requisito(metodo, segs);
    }

    /** Todas las claves que nombran las reglas (para la prueba que las coteja con {@link #KEYS}). */
    static Set<String> clavesUsadas() {
        Set<String> out = new LinkedHashSet<>();
        for (Regla r : REGLAS) {
            if (r.dueno != null) out.add(r.dueno);
            r.extra.values().forEach(ps -> ps.forEach(p -> out.add(p.substring(0, p.indexOf('|')))));
            r.fijo.values().forEach(req -> req.anyOf().forEach(p -> out.add(p.substring(0, p.indexOf('|')))));
        }
        return out;
    }

    // ── Construcción de reglas ──

    private static Regla recurso(String patron, String dueno) {
        return new Regla(patron, dueno);
    }

    private static Regla libre(String patron) {
        return new Regla(patron, null).fijo("*", Requirement.free(patron));
    }

    private static Regla delegada(String patron) {
        return new Regla(patron, null).fijo("*", Requirement.delegated(patron));
    }

    private static Regla rutaLibre(String metodo, String patron) {
        return new Regla(patron, null).fijo(metodo, Requirement.free(metodo + " " + patron));
    }

    private static Regla ruta(String metodo, String patron, String... permisos) {
        for (String p : permisos) validarPermiso(p);
        return new Regla(patron, null).fijo(metodo, Requirement.anyOf(metodo + " " + patron, List.of(permisos)));
    }

    private static void validarPermiso(String p) {
        int i = p.indexOf('|');
        if (i <= 0 || !ACTIONS.contains(p.substring(i + 1))) {
            throw new IllegalArgumentException("Permiso mal escrito en el catálogo: " + p);
        }
    }

    private static Section seccion(String code, String label, Item... items) {
        return new Section(code, label, List.of(items));
    }

    private static Item item(String key, String label) {
        return new Item(key, label, false);
    }

    private static Item exento(String key, String label) {
        return new Item(key, label, true);
    }

    private static Map<String, String> claves(List<Section> secciones) {
        Map<String, String> m = new LinkedHashMap<>();
        secciones.forEach(sec -> sec.items().stream().filter(i -> !i.exempt()).forEach(i -> {
            if (m.put(i.key(), i.label()) != null) {
                throw new IllegalStateException("Clave de permiso repetida: " + i.key());
            }
        }));
        return Collections.unmodifiableMap(m);
    }

    // ── Rutas ──

    private static final Pattern ID = Pattern.compile(
            "\\d+|[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Set<String> CONSULTAS = Set.of("preview", "calculate", "evaluate");

    static String[] segmentos(String path) {
        String p = path == null ? "" : path;
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        return Arrays.stream(p.split("/")).filter(s -> !s.isEmpty()).toArray(String[]::new);
    }

    private static final class Regla {
        final String patron;
        final String[] segs;
        /** Clave dueña; null en las reglas de requisito fijo. */
        final String dueno;
        boolean lecturaLibre;
        /** Acción → permisos aceptados además del de la clave dueña. */
        final Map<String, List<String>> extra = new LinkedHashMap<>();
        /** Método ("*" = cualquiera) → requisito fijo. */
        final Map<String, Requirement> fijo = new LinkedHashMap<>();

        Regla(String patron, String dueno) {
            this.patron = patron;
            this.segs = segmentos(patron);
            this.dueno = dueno;
        }

        Regla leen(String... claves) { return agregar("ver", claves); }
        Regla crean(String... claves) { return agregar("crear", claves); }
        Regla editan(String... claves) { return agregar("editar", claves); }
        Regla eliminan(String... claves) { return agregar("eliminar", claves); }

        /** Otra pantalla administra lo mismo (p. ej. categorías desde Mantenimientos y Materia prima). */
        Regla administran(String... claves) {
            return leen(claves).crean(claves).editan(claves).eliminan(claves);
        }

        Regla lecturaLibre() {
            this.lecturaLibre = true;
            return this;
        }

        Regla fijo(String metodo, Requirement r) {
            fijo.put(metodo, r);
            return this;
        }

        private Regla agregar(String accion, String... claves) {
            List<String> l = extra.computeIfAbsent(accion, a -> new ArrayList<>());
            for (String c : claves) {
                String p = c.contains("|") ? c : c + "|" + accion;
                validarPermiso(p);
                l.add(p);
            }
            return this;
        }

        boolean aplica(String metodo) {
            return dueno != null || fijo.containsKey("*") || fijo.containsKey(normalizar(metodo));
        }

        boolean coincide(String[] path) {
            if (path.length < segs.length) return false;
            for (int i = 0; i < segs.length; i++) {
                if (!segs[i].equals("*") && !segs[i].equals(path[i])) return false;
            }
            return true;
        }

        /** Más segmentos gana; con el mismo largo, menos comodines. */
        int peso() {
            int comodines = (int) Arrays.stream(segs).filter("*"::equals).count();
            return segs.length * 100 - comodines;
        }

        Requirement requisito(String metodo, String[] path) {
            Requirement f = fijo.get(normalizar(metodo));
            if (f == null) f = fijo.get("*");
            if (f != null) return f;
            String accion = accion(metodo, path);
            if (lecturaLibre && accion.equals("ver")) return Requirement.free(patron);
            List<String> permisos = new ArrayList<>();
            permisos.add(dueno + "|" + accion);
            for (String p : extra.getOrDefault(accion, List.of())) {
                if (!permisos.contains(p)) permisos.add(p);
            }
            return Requirement.anyOf(patron, permisos);
        }

        private String accion(String metodo, String[] path) {
            return switch (normalizar(metodo)) {
                case "GET" -> "ver";
                case "PUT", "PATCH" -> "editar";
                case "DELETE" -> "eliminar";
                case "POST" -> {
                    boolean consulta = false;
                    boolean sobreRegistro = false;
                    for (int i = segs.length; i < path.length; i++) {
                        if (CONSULTAS.contains(path[i])) consulta = true;
                        if (ID.matcher(path[i]).matches()) sobreRegistro = true;
                    }
                    yield consulta ? "ver" : sobreRegistro ? "editar" : "crear";
                }
                default -> "editar";
            };
        }

        private static String normalizar(String metodo) {
            return metodo.equals("HEAD") || metodo.equals("OPTIONS") ? "GET" : metodo;
        }
    }
}
