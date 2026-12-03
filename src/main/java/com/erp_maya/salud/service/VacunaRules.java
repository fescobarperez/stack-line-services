package com.erp_maya.salud.service;

import com.erp_maya.inventory.service.StockService;
import com.erp_maya.salud.dto.SuppliesDtos;
import io.micronaut.core.annotation.Nullable;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Vacunas al carnet desde los insumos de la cita (fase 5, mejora 1), sin base
 * de datos para probarlo solo.
 *
 * Qué es vacuna lo dice la ficha del producto («Es vacuna»). Al cerrar la
 * lista de insumos, cada renglón con una vacuna queda en el carnet del
 * paciente con el lote del que salió y la fecha de la cita.
 */
final class VacunaRules {

    private VacunaRules() {}

    static final int MAX_NOMBRE = 120;
    static final int MAX_LOTE = 40;

    /** El lote que se anota: código, vencimiento y, si fue uno solo, su id. */
    record Lote(@Nullable Long lotId, @Nullable String code, @Nullable LocalDate expiry) {}

    /**
     * De qué lote se anota la vacuna, a partir de los lotes de los que salió
     * el renglón. Uno: ese. Varios (raro: más de una dosis repartida entre
     * lotes): los códigos juntos y el vencimiento más cercano, sin id.
     * Ninguno (producto sin lotes): vacío.
     */
    static Lote lote(List<SuppliesDtos.UsedLot> usados) {
        List<SuppliesDtos.UsedLot> conLote = usados.stream().filter(u -> u.code() != null).toList();
        if (conLote.isEmpty()) return new Lote(null, null, null);
        if (conLote.size() == 1) {
            SuppliesDtos.UsedLot u = conLote.get(0);
            return new Lote(u.lotId(), recortar(u.code(), MAX_LOTE), u.expiry());
        }
        String codigos = conLote.stream().map(SuppliesDtos.UsedLot::code).distinct().collect(Collectors.joining(", "));
        LocalDate vence = conLote.stream().map(SuppliesDtos.UsedLot::expiry).filter(Objects::nonNull)
                .min(LocalDate::compareTo).orElse(null);
        return new Lote(null, recortar(codigos, MAX_LOTE), vence);
    }

    /** El nombre en el carnet: el del producto, recortado a lo que cabe. */
    static String nombre(String producto) {
        return recortar(producto == null || producto.isBlank() ? "Vacuna" : producto.trim(), MAX_NOMBRE);
    }

    /** La fecha de aplicación: la de la cita en hora de Guatemala; sin cita fechada, la del cierre. */
    static LocalDate dia(@Nullable Instant cita, Instant cierre) {
        return LocalDate.ofInstant(cita != null ? cita : cierre, StockService.GUATEMALA);
    }

    private static String recortar(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
