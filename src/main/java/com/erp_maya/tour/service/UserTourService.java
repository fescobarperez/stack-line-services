package com.erp_maya.tour.service;

import com.erp_maya.tour.dto.UserTourDtos;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.regex.Pattern;

/** Qué recorridos guiados ya vio cada usuario. Cada quien solo ve y cambia lo suyo. */
@Singleton
public class UserTourService {

    private static final Pattern CODIGO = Pattern.compile("[a-z][a-z0-9_]{0,39}");

    /** Ajuste de la empresa: apagado, los recorridos no salen solos (el botón de ayuda los sigue abriendo). */
    static final String AJUSTE = "tours.enabled";

    private final EntityManager em;
    private final CompanySettingRepository settings;

    public UserTourService(EntityManager em, CompanySettingRepository settings) {
        this.em = em;
        this.settings = settings;
    }

    @Transactional
    public UserTourDtos.Status status(Long companyId, Long userId) {
        String ajuste = settings.findByCompanyIdAndSettingKey(companyId, AJUSTE)
                .map(CompanySetting::getSettingValue).orElse(null);
        return new UserTourDtos.Status(activos(ajuste), seen(companyId, userId));
    }

    /** Sin guardar, o guardado en blanco, están activos. */
    static boolean activos(@Nullable String ajuste) {
        return ajuste == null || !"false".equalsIgnoreCase(ajuste.trim());
    }

    private List<UserTourDtos.Seen> seen(Long companyId, Long userId) {
        @SuppressWarnings("unchecked")
        List<Object[]> filas = em.createNativeQuery("""
                SELECT tour, version, status FROM user_tours
                WHERE user_id = ? AND company_id = ? ORDER BY tour
                """)
                .setParameter(1, userId)
                .setParameter(2, companyId)
                .getResultList();
        return filas.stream()
                .map(f -> new UserTourDtos.Seen((String) f[0], ((Number) f[1]).intValue(), (String) f[2]))
                .toList();
    }

    /**
     * Anota que lo vio. Repetirlo y omitirlo no borra que ya lo había terminado,
     * y una pestaña vieja no baja la versión.
     */
    @Transactional
    public void save(Long companyId, Long userId, String tour, UserTourDtos.Request req) {
        em.createNativeQuery("""
                INSERT INTO user_tours AS t (user_id, tour, company_id, version, status, last_step, seen_at)
                VALUES (?, ?, ?, ?, ?, CAST(? AS VARCHAR), now())
                ON CONFLICT (user_id, tour) DO UPDATE SET
                  version = EXCLUDED.version,
                  status = EXCLUDED.status,
                  last_step = EXCLUDED.last_step,
                  seen_at = EXCLUDED.seen_at
                WHERE EXCLUDED.version > t.version
                   OR (EXCLUDED.version = t.version
                       AND NOT (t.status = 'completed' AND EXCLUDED.status = 'skipped'))
                """)
                .setParameter(1, userId)
                .setParameter(2, codigo(tour))
                .setParameter(3, companyId)
                .setParameter(4, req.version())
                .setParameter(5, req.status())
                .setParameter(6, paso(req))
                .executeUpdate();
    }

    static String codigo(String tour) {
        if (tour == null || !CODIGO.matcher(tour).matches()) {
            throw new IllegalStateException("Recorrido no válido: " + tour);
        }
        return tour;
    }

    /** Solo importa en cuál se fue; quien lo terminó pasó por todos. */
    static @Nullable String paso(UserTourDtos.Request req) {
        String p = req.lastStep();
        return "completed".equals(req.status()) || p == null || p.isBlank() ? null : p.trim();
    }
}
