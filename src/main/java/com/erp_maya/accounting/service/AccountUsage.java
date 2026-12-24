package com.erp_maya.accounting.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Dónde se usa una cuenta contable, y con eso si se puede eliminar o suspender.
 *
 * Eliminar exige que nadie la use. Suspender es más laxo: los movimientos que
 * ya tiene no estorban —para eso existe—, pero sí lo que la usaría en la
 * siguiente partida. Suspender la «Caja» de la plantilla de ventas detendría
 * el punto de venta.
 *
 * Lógica pura, sin base de datos, para probarla sola.
 */
public record AccountUsage(List<Use> uses) {

    public enum Kind { SUBACCOUNTS, MOVEMENTS, TEMPLATES, BANK_ACCOUNTS, SETTINGS, BUDGETS }

    /** Para qué puede estar configurada una cuenta, dicho en español. */
    static final Map<String, String> AJUSTES = Map.of(
            "bank_payments", "los cobros por banco",
            "asset_disposal", "la baja de activos fijos",
            "year_close", "el cierre del ejercicio");

    /**
     * Un uso de la cuenta.
     *
     * @param count    cuántos son
     * @param names    cuáles son; vacío en los movimientos, que solo se cuentan.
     *                 En los ajustes van los códigos de {@link #AJUSTES}, que la pantalla traduce
     * @param blocking los que además impiden suspenderla
     */
    public record Use(Kind kind, long count, List<String> names, List<String> blocking) {}

    public boolean canDelete() {
        return uses.isEmpty();
    }

    public boolean canSuspend() {
        return uses.stream().allMatch(u -> u.blocking().isEmpty());
    }

    /** Por qué no se puede eliminar, o null si se puede. */
    public String deleteError(String code) {
        if (canDelete()) return null;
        List<String> motivos = new ArrayList<>();
        for (Use u : uses) motivos.add(motivo(u.kind(), u.count(), u.names()));
        return "La cuenta " + code + " está en uso y no se puede eliminar: " + String.join("; ", motivos) + ".";
    }

    /** Por qué no se puede suspender, o null si se puede. */
    public String suspendError(String code) {
        return impedimento("La cuenta " + code + " no se puede suspender todavía", uses);
    }

    /**
     * Por qué no puede pasar de detalle a agrupadora, o null si puede. Una
     * agrupadora no recibe partidas, así que detiene lo mismo que suspenderla.
     * Las subcuentas no estorban: para agruparlas se hace el cambio.
     */
    public String groupingError(String code) {
        return impedimento("La cuenta " + code + " tiene que seguir siendo de detalle",
                uses.stream().filter(u -> u.kind() != Kind.SUBACCOUNTS).toList());
    }

    private static String impedimento(String inicio, List<Use> uses) {
        List<String> motivos = new ArrayList<>();
        for (Use u : uses) {
            if (!u.blocking().isEmpty()) motivos.add(motivo(u.kind(), u.blocking().size(), u.blocking()));
        }
        return motivos.isEmpty() ? null : inicio + ": " + String.join("; ", motivos) + ". Cámbialo primero.";
    }

    private static String motivo(Kind kind, long count, List<String> names) {
        String cuales = String.join(", ", names);
        return switch (kind) {
            case SUBACCOUNTS -> "tiene subcuentas (" + cuales + ")";
            case MOVEMENTS -> count == 1 ? "tiene 1 movimiento" : "tiene " + count + " movimientos";
            case TEMPLATES -> "está en plantillas de partidas (" + cuales + ")";
            case BANK_ACCOUNTS -> "está asignada a cuentas bancarias (" + cuales + ")";
            case SETTINGS -> "está configurada para "
                    + String.join(" y ", names.stream().map(AJUSTES::get).toList());
            case BUDGETS -> "está en presupuestos (" + cuales + ")";
        };
    }
}
