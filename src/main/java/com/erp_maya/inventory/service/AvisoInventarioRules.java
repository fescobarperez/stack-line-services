package com.erp_maya.inventory.service;

import com.erp_maya.inventory.dto.StockDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * El resumen diario de alertas de inventario por WhatsApp (fase 4b), sin base
 * de datos para probarlo solo.
 *
 * Todo sale de la configuración de la empresa (Configuración → Inventario):
 * si se envía, a qué hora y qué días, qué permiso deben tener quienes lo
 * reciben y qué tipos de alerta cuenta. El texto final del mensaje y la
 * plantilla de Meta están en el playbook de TINO; aquí solo se arman los datos.
 */
public final class AvisoInventarioRules {

    private AvisoInventarioRules() {}

    public static final String ENABLED = "inventory.alerts.whatsapp.enabled";
    public static final String HOUR = "inventory.alerts.whatsapp.hour";
    public static final String DAYS = "inventory.alerts.whatsapp.days";
    public static final String PERMISSION = "inventory.alerts.whatsapp.permission";
    public static final String TYPES = "inventory.alerts.whatsapp.types";

    static final int HORA = 7;
    /** Lunes a sábado (1 = lunes … 7 = domingo). */
    static final Set<Integer> DIAS = Set.of(1, 2, 3, 4, 5, 6);
    static final String PERMISO = "inventory|ver";
    /** Lo que pide acción; «attention» (vence con tiempo) queda fuera. */
    static final Set<String> TIPOS = Set.of("expired", "expiring", "below_min", "reorder");
    static final int MAX_DETALLE = 5;

    public record Config(boolean activo, int hora, Set<Integer> dias, String permiso, Set<String> tipos) {}

    /** La configuración a partir de los ajustes de la empresa (clave → valor); lo que falta o no se entiende, por defecto. */
    public static Config config(Map<String, String> v) {
        boolean activo = "true".equalsIgnoreCase(texto(v.get(ENABLED)));
        int hora = HORA;
        String h = texto(v.get(HOUR));
        if (h != null && h.matches("\\d{1,2}") && Integer.parseInt(h) <= 23) hora = Integer.parseInt(h);
        Set<Integer> dias = lista(v.get(DAYS)).stream().filter(x -> x.matches("[1-7]")).map(Integer::valueOf)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        String permiso = texto(v.get(PERMISSION));
        Set<String> tipos = lista(v.get(TYPES)).stream().filter(TIPOS_VALIDOS::contains)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return new Config(activo, hora, dias.isEmpty() ? DIAS : dias,
                permiso == null || !permiso.contains("|") ? PERMISO : permiso, tipos.isEmpty() ? TIPOS : tipos);
    }

    static final Set<String> TIPOS_VALIDOS = Set.of("expired", "expiring", "attention", "below_min", "reorder");

    /** Si ya toca hoy: un día configurado y la hora llegó (después de esa hora, hasta medianoche). */
    public static boolean toca(LocalDateTime ahora, Config c) {
        return c.activo() && c.dias().contains(ahora.getDayOfWeek().getValue()) && ahora.getHour() >= c.hora();
    }

    /** «martes 1 de diciembre». */
    public static String fecha(LocalDate d) {
        Locale es = Locale.forLanguageTag("es");
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, es) + " " + d.getDayOfMonth() + " de "
                + d.getMonth().getDisplayName(TextStyle.FULL, es);
    }

    /** Las alertas que cuenta la configuración, en el orden del centro de alertas. */
    public static List<StockDtos.AlertItem> filtrar(List<StockDtos.AlertItem> items, Config c) {
        return items.stream().filter(a -> c.tipos().contains(a.type())).toList();
    }

    /** «2 lotes vencidos, 1 por vencer y 3 insumos bajo el mínimo». */
    public static String resumen(List<StockDtos.AlertItem> items) {
        long vencidos = contar(items, "expired");
        long porVencer = contar(items, "expiring") + contar(items, "attention");
        long bajoMinimo = contar(items, "below_min");
        long reorden = contar(items, "reorder");
        List<String> partes = new ArrayList<>();
        if (vencidos > 0) partes.add(vencidos + (vencidos == 1 ? " lote vencido" : " lotes vencidos"));
        if (porVencer > 0) partes.add(porVencer + " por vencer");
        if (bajoMinimo > 0) partes.add(bajoMinimo + (bajoMinimo == 1 ? " insumo bajo el mínimo" : " insumos bajo el mínimo"));
        if (reorden > 0) partes.add(reorden + " en punto de reorden");
        if (partes.isEmpty()) return "sin alertas";
        if (partes.size() == 1) return partes.get(0);
        return String.join(", ", partes.subList(0, partes.size() - 1)) + " y " + partes.get(partes.size() - 1);
    }

    /** Las primeras alertas, una por línea, para que se entienda sin abrir el ERP. */
    public static List<String> detalle(List<StockDtos.AlertItem> items) {
        return items.stream().limit(MAX_DETALLE).map(AvisoInventarioRules::linea).toList();
    }

    static String linea(StockDtos.AlertItem a) {
        String donde = a.branchName() == null ? "todas las sucursales"
                : a.branchName() + " · " + (a.locationName() == null ? "Bodega" : a.locationName());
        String que = a.productName() + (a.lotCode() == null ? "" : " (lote " + a.lotCode() + ")");
        String estado = switch (a.type()) {
            case "expired" -> "venció hace " + Math.abs(a.daysLeft() == null ? 0 : a.daysLeft()) + " días";
            case "expiring", "attention" -> a.daysLeft() != null && a.daysLeft() == 0 ? "vence hoy"
                    : "vence en " + a.daysLeft() + " días";
            case "below_min" -> "quedan " + plano(a.quantity()) + " (mínimo " + plano(a.minQty()) + ")";
            case "reorder" -> "quedan " + plano(a.quantity()) + " (reorden " + plano(a.reorderQty()) + ")";
            default -> a.type();
        };
        return que + ": " + estado + " · " + donde;
    }

    private static long contar(List<StockDtos.AlertItem> items, String tipo) {
        return items.stream().filter(a -> tipo.equals(a.type())).count();
    }

    private static String plano(@Nullable BigDecimal v) {
        return v == null ? "0" : v.stripTrailingZeros().toPlainString();
    }

    private static @Nullable String texto(@Nullable String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static List<String> lista(@Nullable String s) {
        if (s == null || s.isBlank()) return List.of();
        return Arrays.stream(s.split(",")).map(String::trim).filter(x -> !x.isEmpty()).toList();
    }
}
