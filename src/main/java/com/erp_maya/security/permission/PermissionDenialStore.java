package com.erp_maya.security.permission;

import io.micronaut.core.annotation.Nullable;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * Las llamadas que el rol no permitía (permission_denials), agrupadas por
 * día, rol, método y regla. En modo «audit» es lo que se revisa antes de
 * pasar a «enforce»: cada fila es un rol al que le falta un permiso o una
 * regla del catálogo que hay que corregir.
 */
@Singleton
public class PermissionDenialStore {

    static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");
    static final int MAX_FILAS = 200;

    /** {@code requiredLabels}: los mismos permisos con el nombre de la pantalla («Facturación · eliminar»). */
    @Serdeable
    public record Summary(String method, String rule, List<String> required, List<String> requiredLabels,
                          @Nullable Long roleId,
                          @Nullable String roleName, boolean viaAgent, boolean enforced, long hits,
                          @Nullable Instant lastAt, @Nullable String lastPath, @Nullable String lastUser) {}

    private final EntityManager em;

    public PermissionDenialStore(EntityManager em) {
        this.em = em;
    }

    /** Suma una negación. Transacción propia: corre en el filtro, antes de cualquier otra. */
    @Transactional(TxType.REQUIRES_NEW)
    public void record(Long companyId, @Nullable Long roleId, @Nullable Long userId, String method,
                       Requirement requirement, String path, boolean viaAgent, boolean enforced) {
        em.createNativeQuery("""
                INSERT INTO permission_denials
                  (company_id, day, role_id, method, rule, required, via_agent, enforced,
                   hits, last_user_id, last_path, last_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, CAST(? AS BIGINT), ?, now())
                ON CONFLICT (company_id, day, role_id, method, rule, via_agent, enforced) DO UPDATE SET
                  hits = permission_denials.hits + 1,
                  required = EXCLUDED.required,
                  last_user_id = EXCLUDED.last_user_id,
                  last_path = EXCLUDED.last_path,
                  last_at = now()
                """)
                .setParameter(1, companyId)
                .setParameter(2, LocalDate.now(GUATEMALA))
                .setParameter(3, roleId == null ? 0L : roleId)
                .setParameter(4, method)
                .setParameter(5, recortar(requirement.rule(), 160))
                .setParameter(6, recortar(String.join(",", requirement.anyOf()), 500))
                .setParameter(7, viaAgent)
                .setParameter(8, enforced)
                .setParameter(9, userId)
                .setParameter(10, recortar(path, 300))
                .executeUpdate();
    }

    /** Lo negado en los últimos {@code days} días, lo más frecuente primero. */
    @Transactional
    public List<Summary> summary(Long companyId, int days) {
        LocalDate desde = LocalDate.now(GUATEMALA).minusDays(Math.max(days, 1) - 1L);
        @SuppressWarnings("unchecked")
        List<Object[]> filas = em.createNativeQuery("""
                SELECT x.method, x.rule, x.required, x.role_id, r.name, x.via_agent, x.enforced,
                       x.hits, x.last_at, x.last_path, u.name
                FROM (
                  SELECT method, rule, required, role_id, via_agent, enforced,
                         SUM(hits) AS hits, MAX(last_at) AS last_at,
                         (array_agg(last_path ORDER BY last_at DESC))[1] AS last_path,
                         (array_agg(last_user_id ORDER BY last_at DESC))[1] AS last_user_id
                  FROM permission_denials
                  WHERE company_id = ? AND day >= ?
                  GROUP BY method, rule, required, role_id, via_agent, enforced
                ) x
                LEFT JOIN roles r ON r.id = x.role_id
                LEFT JOIN users u ON u.id = x.last_user_id
                ORDER BY x.hits DESC, x.last_at DESC
                LIMIT %d
                """.formatted(MAX_FILAS))
                .setParameter(1, companyId)
                .setParameter(2, desde)
                .getResultList();
        return filas.stream().map(f -> {
            long role = ((Number) f[3]).longValue();
            String req = (String) f[2];
            List<String> required = req == null || req.isEmpty() ? List.of() : List.of(req.split(","));
            return new Summary((String) f[0], (String) f[1], required,
                    required.stream().map(PermissionDenialStore::etiqueta).toList(),
                    role == 0 ? null : role, (String) f[4],
                    Boolean.TRUE.equals(f[5]), Boolean.TRUE.equals(f[6]),
                    ((Number) f[7]).longValue(), instante(f[8]), (String) f[9], (String) f[10]);
        }).toList();
    }

    /** "billing|eliminar" → "Facturación · eliminar". */
    static String etiqueta(String permiso) {
        int i = permiso.indexOf('|');
        if (i < 0) return permiso;
        String clave = permiso.substring(0, i);
        return PermissionCatalog.KEYS.getOrDefault(clave, clave) + " · " + permiso.substring(i + 1);
    }

    private static @Nullable Instant instante(@Nullable Object o) {
        if (o instanceof Instant i) return i;
        if (o instanceof OffsetDateTime odt) return odt.toInstant();
        if (o instanceof Timestamp ts) return ts.toInstant();
        return null;
    }

    private static @Nullable String recortar(@Nullable String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
