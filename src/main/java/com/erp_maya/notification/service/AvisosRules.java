package com.erp_maya.notification.service;

import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Qué puede avisar la campana, a quién y con cuántos días, sin base de datos
 * para probarlo solo.
 *
 * Cada empresa decide en Configuración → Notificaciones qué avisos apaga y
 * con cuánta anticipación salen. Quien mira solo recibe los de los módulos de
 * su plan y las pantallas que puede ver: se decide aquí y no en la app, porque
 * varios avisos hablan de dinero o de pacientes.
 */
public final class AvisosRules {

    private AvisosRules() {}

    /** Lista separada por comas de los avisos apagados. Sin guardar, salen todos. */
    public static final String DISABLED = "notifications.disabled";
    /** Días de anticipación para avisar que vence una factura de proveedor. */
    public static final String PAYABLE_DAYS = "notifications.payable_days";
    /** Días de anticipación para avisar que vence una cotización enviada. */
    public static final String QUOTE_DAYS = "notifications.quote_days";
    /** Días que se sigue mostrando lo que ya pasó: decisiones y cierres de caja. */
    public static final String RECENT_DAYS = "notifications.recent_days";
    /** Diferencia de caja, en quetzales, desde la que se avisa. */
    public static final String CASH_MIN = "notifications.cash_min_difference";

    /** Días de anticipación para avisar que vence un paquete de sesiones. */
    public static final String PACKAGE_DAYS = "notifications.package_days";
    /** Porcentaje de lo contratado desde el que se avisa el costo de un proyecto. */
    public static final String PROJECT_PCT = "notifications.project_pct";
    /** Porcentaje del presupuesto anual desde el que se avisa su ejecución. */
    public static final String BUDGET_PCT = "notifications.budget_pct";
    /** Día del mes desde el que se avisa que el mes anterior sigue sin conciliar. */
    public static final String RECONCILE_DAY = "notifications.reconcile_day";

    static final int DIAS_PAGO = 7;
    static final int DIAS_COTIZACION = 3;
    static final int DIAS_RECIENTES = 3;
    static final int DIAS_PAQUETE = 15;
    static final int PORCENTAJE = 80;
    static final int DIA_CONCILIACION = 5;

    /**
     * Un aviso configurable. `todos` son los permisos que exige; `alguno`, los
     * que bastan. Vacíos: no depende de una pantalla (Autorizaciones filtra
     * por nivel o por quien la pidió).
     */
    public record Aviso(String id, @Nullable String modulo, List<String> todos, List<String> alguno) {}

    private static Aviso aviso(String id, @Nullable String modulo, String... permisos) {
        return new Aviso(id, modulo, List.of(permisos), List.of());
    }

    /** El catálogo, en el orden en que se muestran: primero lo que espera por alguien. */
    public static final List<Aviso> AVISOS = List.of(
            aviso("auth_pending", null),
            aviso("auth_resolved", null),
            // Cómo sigue un paciente es dato clínico: pide también ver el expediente.
            aviso("followup_worse", "salud", "salud_followup|ver", "clinical_record|ver"),
            aviso("cash_open", "pos", "cash|ver"),
            aviso("cash_difference", "pos", "cash|ver"),
            aviso("quote_new", "quotes", "quotes|ver"),
            aviso("quote_change", "quotes", "quotes|ver"),
            aviso("quote_decision", "quotes", "quotes|ver"),
            aviso("quote_expiring", "quotes", "quotes|ver"),
            aviso("project_cost", "quotes", "projects|ver"),
            aviso("project_late", "quotes", "projects|ver"),
            aviso("appointment_new", "salud", "agenda|ver"),
            aviso("appointment_reminder", "salud", "agenda|ver"),
            aviso("followup_overdue", "salud", "salud_followup|ver"),
            aviso("package_expiring", "salud", "salud_billing|ver"),
            new Aviso("fel_rejected", "fel", List.of(), List.of("billing|ver", "fel|ver")),
            new Aviso("fel_pending", "fel", List.of(), List.of("billing|ver", "fel|ver")),
            aviso("credit_note_fel", "pos", "returns|ver"),
            aviso("payable_overdue", "purchases", "cxp|ver"),
            aviso("payable_due", "purchases", "cxp|ver"),
            aviso("receivable_overdue", "commercial", "cxc|ver"),
            aviso("purchase_pending", "purchases", "purchases|ver"),
            aviso("transfer_transit", "inventory_plus", "transfers|ver"),
            aviso("count_open", "inventory_plus", "stockcount|ver"),
            aviso("count_difference", "inventory_plus", "stockcount|ver"),
            aviso("budget_execution", "accounting", "presupuestos|ver"),
            aviso("bank_unreconciled", "accounting", "bankrec|ver"),
            aviso("bank_difference", "accounting", "bankrec|ver"),
            aviso("inventory", null, "inventory|ver"));

    private static final Map<String, Aviso> POR_ID = AVISOS.stream()
            .collect(Collectors.toMap(Aviso::id, a -> a, (a, b) -> a, LinkedHashMap::new));

    public record Config(Set<String> apagados, int diasPago, int diasCotizacion, int diasRecientes, BigDecimal minimoCaja,
                         int diasPaquete, int pctProyecto, int pctPresupuesto, int diaConciliacion) {}

    /** La configuración a partir de los ajustes de la empresa; lo que falta o no se entiende, por defecto. */
    public static Config config(Map<String, String> v) {
        Set<String> apagados = Stream.of(texto(v.get(DISABLED)).split(","))
                .map(String::trim).filter(POR_ID::containsKey).collect(Collectors.toUnmodifiableSet());
        return new Config(apagados,
                entero(v.get(PAYABLE_DAYS), DIAS_PAGO, 0, 999),
                entero(v.get(QUOTE_DAYS), DIAS_COTIZACION, 0, 999),
                entero(v.get(RECENT_DAYS), DIAS_RECIENTES, 1, 999),
                monto(v.get(CASH_MIN)),
                entero(v.get(PACKAGE_DAYS), DIAS_PAQUETE, 0, 999),
                entero(v.get(PROJECT_PCT), PORCENTAJE, 1, 100),
                entero(v.get(BUDGET_PCT), PORCENTAJE, 1, 100),
                // Hasta 28: un 31 nunca llegaría en febrero.
                entero(v.get(RECONCILE_DAY), DIA_CONCILIACION, 1, 28));
    }

    /** Si ese aviso le toca a quien tiene esos permisos y ese plan, y la empresa no lo apagó. */
    public static boolean toca(String id, Config c, Set<String> permisos, Collection<String> modulos) {
        Aviso a = POR_ID.get(id);
        if (a == null || c.apagados().contains(id)) return false;
        if (a.modulo() != null && !modulos.contains(a.modulo())) return false;
        if (permisos.contains("*")) return true;
        return permisos.containsAll(a.todos())
                && (a.alguno().isEmpty() || a.alguno().stream().anyMatch(permisos::contains));
    }

    private static String texto(@Nullable String s) {
        return s == null ? "" : s.trim();
    }

    private static int entero(@Nullable String s, int porDefecto, int minimo, int maximo) {
        String x = texto(s);
        return x.matches("\\d{1,3}") ? Math.min(maximo, Math.max(minimo, Integer.parseInt(x))) : porDefecto;
    }

    private static BigDecimal monto(@Nullable String s) {
        String x = texto(s);
        return x.matches("\\d{1,9}(\\.\\d{1,2})?") ? new BigDecimal(x) : BigDecimal.ZERO;
    }
}
