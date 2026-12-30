package com.erp_maya.inventory.service;

import com.erp_maya.common.TenantContext;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Query;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * La existencia inicial de muchos productos a la vez. Es lo único que mueve
 * existencias sin pasar por {@link StockService#move}: uno por uno, 15,000
 * productos tardaban minutos con la bodega apartada.
 *
 * <p>Solo sirve para arrancar: entra en la bodega de la sucursal y nada más en
 * productos que ahí nunca se han movido, sin lotes. Por eso repetirla no suma dos veces.
 */
@Singleton
public class OpeningStock {

    /** @param productIds en los que sí entró; @param value lo que suman al inventario, con dos decimales */
    public record Result(Set<Long> productIds, BigDecimal value) {}

    private final EntityManager em;
    private final StockService stock;
    private final TenantContext tenant;

    public OpeningStock(EntityManager em, StockService stock, TenantContext tenant) {
        this.em = em;
        this.stock = stock;
        this.tenant = tenant;
    }

    /**
     * Deja también el costo promedio de los que no lo tienen: sin él, la primera
     * compra pondría su costo a todo lo que ya había y el inventario dejaría de
     * valer lo que dice su partida.
     */
    @Transactional
    public Result enter(Long branchId, @Nullable Long userId, String refType, String refId, Map<Long, BigDecimal> quantities) {
        if (quantities.isEmpty()) return new Result(Set.of(), BigDecimal.ZERO);
        stock.lock(quantities.keySet());
        em.flush();
        List<Long> ids = new ArrayList<>(quantities.keySet());
        Query entrada = em.createNativeQuery("""
                INSERT INTO stock_movements (company_id, product_id, branch_id, user_id, movement_type, quantity, ref_type, ref_id, unit_cost)
                SELECT p.company_id, p.id, :sucursal, CAST(:usuario AS BIGINT), 'adjustment', CAST(x.cantidad AS NUMERIC), :tipo, :referencia,
                       CASE WHEN p.avg_cost > 0 THEN p.avg_cost WHEN p.cost > 0 THEN p.cost END
                  FROM unnest(string_to_array(:ids, ','), string_to_array(:cantidades, ',')) AS x(id, cantidad)
                  JOIN products p ON p.id = CAST(x.id AS BIGINT) AND p.company_id = :empresa
                 WHERE coalesce(p.tracks_stock, TRUE) AND p.lot_control = 'none' AND CAST(x.cantidad AS NUMERIC) > 0
                   AND NOT EXISTS (SELECT 1 FROM stock_movements m WHERE m.product_id = p.id AND m.branch_id = :sucursal)
                   AND NOT EXISTS (SELECT 1 FROM product_stock s WHERE s.product_id = p.id AND s.branch_id = :sucursal AND s.quantity <> 0)
                """);
        // Como un solo texto cada uno: un parámetro por producto no cabe en una consulta con miles.
        entrada.setParameter("ids", ids.stream().map(String::valueOf).collect(Collectors.joining(",")));
        entrada.setParameter("cantidades", ids.stream().map(id -> quantities.get(id).toPlainString()).collect(Collectors.joining(",")));
        entrada.setParameter("sucursal", branchId);
        entrada.setParameter("usuario", userId == null ? null : userId.toString());
        referencia(entrada, refType, refId).executeUpdate();

        referencia(em.createNativeQuery("""
                INSERT INTO product_stock (company_id, product_id, branch_id, quantity)
                SELECT m.company_id, m.product_id, m.branch_id, m.quantity FROM stock_movements m
                 WHERE m.company_id = :empresa AND m.ref_type = :tipo AND m.ref_id = :referencia
                ON CONFLICT (company_id, product_id, branch_id, coalesce(location_id, CAST(0 AS BIGINT)), batch)
                DO UPDATE SET quantity = product_stock.quantity + EXCLUDED.quantity, updated_at = now()
                """), refType, refId).executeUpdate();
        referencia(em.createNativeQuery("""
                UPDATE products p SET avg_cost = m.unit_cost FROM stock_movements m
                 WHERE m.company_id = :empresa AND m.ref_type = :tipo AND m.ref_id = :referencia
                   AND p.id = m.product_id AND coalesce(p.avg_cost, 0) <= 0 AND m.unit_cost > 0
                """), refType, refId).executeUpdate();

        @SuppressWarnings("unchecked")
        List<Object[]> hechos = referencia(em.createNativeQuery("""
                SELECT m.product_id, m.quantity * coalesce(m.unit_cost, 0) FROM stock_movements m
                 WHERE m.company_id = :empresa AND m.ref_type = :tipo AND m.ref_id = :referencia
                """), refType, refId).getResultList();
        Set<Long> entraron = new HashSet<>();
        BigDecimal valor = BigDecimal.ZERO;
        for (Object[] h : hechos) {
            entraron.add(((Number) h[0]).longValue());
            valor = valor.add((BigDecimal) h[1]);
        }
        return new Result(entraron, valor.setScale(2, RoundingMode.HALF_UP));
    }

    private Query referencia(Query q, String tipo, String id) {
        return q.setParameter("empresa", tenant.getCompanyId()).setParameter("tipo", tipo).setParameter("referencia", id);
    }
}
