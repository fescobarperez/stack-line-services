package com.erp_maya.salud.service;

import com.erp_maya.salud.domain.AppointmentSupply;
import com.erp_maya.salud.dto.SuppliesDtos;
import io.micronaut.core.annotation.Nullable;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Reglas puras de los insumos de la cita, sin base de datos (se prueban solas). */
final class SuppliesRules {

    private SuppliesRules() {}

    /** Cantidad positiva, hasta 3 decimales y con tope. */
    static BigDecimal cantidad(@Nullable BigDecimal v, BigDecimal max) {
        if (v == null || v.signum() <= 0) throw new IllegalStateException("La cantidad debe ser mayor que cero.");
        if (v.stripTrailingZeros().scale() > 3) throw new IllegalStateException("La cantidad admite hasta 3 decimales.");
        if (v.compareTo(max) > 0) throw new IllegalStateException("La cantidad no puede pasar de " + plano(max) + ".");
        return v.setScale(3, RoundingMode.HALF_UP);
    }

    /** El precio de venta del producto, o cero si no tiene. */
    static BigDecimal precio(@Nullable BigDecimal v) {
        return v == null || v.signum() < 0 ? BigDecimal.ZERO.setScale(2) : v.setScale(2, RoundingMode.HALF_UP);
    }

    /** Costo promedio; si no hay, el costo del producto; si tampoco, cero. Igual que el consumo de proyectos. */
    static BigDecimal costoUnitario(@Nullable BigDecimal promedio, @Nullable BigDecimal costo) {
        BigDecimal v = promedio != null && promedio.signum() > 0 ? promedio
                : costo != null && costo.signum() > 0 ? costo : BigDecimal.ZERO;
        return v.setScale(4, RoundingMode.HALF_UP);
    }

    /** Llave de (producto, sucursal, ubicación, lote) para sumar y agrupar. */
    static String clave(Long productId, Long branchId, @Nullable Long locationId, @Nullable Long lotId) {
        return productId + "|" + branchId + "|" + (locationId == null ? 0 : locationId) + "|" + (lotId == null ? 0 : lotId);
    }

    static String plano(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    /**
     * De qué lotes salió un renglón, con la lista ya cerrada. `deAhi` es lo
     * que salió del mismo producto y lugar, por lote (0 = sin lote). Un
     * renglón con lote elegido salió de ese lote; uno automático, de lo que
     * queda después de restar los renglones con lote elegido del mismo lugar.
     */
    static List<SuppliesDtos.UsedLot> lotesDelRenglon(AppointmentSupply s, List<AppointmentSupply> todos,
                                                      Map<Long, SuppliesDtos.UsedLot> deAhi) {
        if (s.getLotId() != null) {
            SuppliesDtos.UsedLot u = deAhi.get(s.getLotId());
            return u == null ? List.of() : List.of(new SuppliesDtos.UsedLot(u.lotId(), u.code(), u.expiry(), s.getQuantity()));
        }
        Map<Long, BigDecimal> resto = new LinkedHashMap<>();
        deAhi.forEach((k, u) -> resto.put(k, u.quantity()));
        for (AppointmentSupply o : todos) {
            if (o == s || o.getLotId() == null) continue;
            if (o.getProductId().equals(s.getProductId()) && o.getBranchId().equals(s.getBranchId())
                    && Objects.equals(o.getLocationId(), s.getLocationId())) {
                resto.merge(o.getLotId(), o.getQuantity().negate(), BigDecimal::add);
            }
        }
        List<SuppliesDtos.UsedLot> out = new ArrayList<>();
        deAhi.forEach((k, u) -> {
            BigDecimal q = resto.getOrDefault(k, BigDecimal.ZERO);
            if (q.signum() > 0) out.add(new SuppliesDtos.UsedLot(u.lotId(), u.code(), u.expiry(), q));
        });
        return out;
    }

    /** El id de la cita de una referencia de movimiento («CITA-15» → 15); nulo si no es de una cita. */
    static @Nullable Long citaDeRef(@Nullable String ref) {
        if (ref == null || !ref.startsWith("CITA-")) return null;
        String n = ref.substring(5);
        if (n.isEmpty() || n.length() > 18 || !n.chars().allMatch(Character::isDigit)) return null;
        return Long.valueOf(n);
    }
}
