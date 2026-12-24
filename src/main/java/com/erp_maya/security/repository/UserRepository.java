package com.erp_maya.security.repository;

import com.erp_maya.security.domain.User;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    List<User> findByCompanyId(Long companyId);

    Optional<User> findByIdAndCompanyId(Long id, Long companyId);

    List<User> findByCompanyIdAndIdIn(Long companyId, Collection<Long> ids);

    Optional<User> findByCompanyIdAndEmail(Long companyId, String email);

    /** Anota que el usuario sigue activo, si no se anotó ya después de `limite`. */
    @Query("UPDATE User u SET u.lastSeenAt = :ahora WHERE u.id = :id AND u.companyId = :companyId "
            + "AND (u.lastSeenAt IS NULL OR u.lastSeenAt < :limite)")
    int updateLastSeen(Long id, Long companyId, Instant ahora, Instant limite);

    /** Usuario de sistema «Asistente» de la empresa (ver ServiceTokenService). */
    Optional<User> findFirstByCompanyIdAndStatus(Long companyId, String status);

    /**
     * Usuarios de la empresa cuyo teléfono termina en esos dígitos (sin
     * contar los de sistema). Como mucho 2: con dos no se sabe quién es.
     */
    @Query(value = "SELECT * FROM users WHERE company_id = :companyId AND status <> 'system' "
            + "AND right(coalesce(phone, ''), :largo) = :ultimos ORDER BY id LIMIT 2",
           nativeQuery = true)
    List<User> findByCompanyIdAndPhoneDigits(Long companyId, String ultimos, int largo);

    /** Cuántos usuarios tienen ese rol: de sistema (el asistente) o personas. */
    @Query("SELECT COUNT(u) FROM User u WHERE u.role.id = :roleId AND u.status = 'system'")
    long countSystemByRole(Long roleId);

    @Query("SELECT COUNT(u) FROM User u WHERE u.role.id = :roleId AND u.status <> 'system'")
    long countPeopleByRole(Long roleId);

    /** Los roles de los usuarios de sistema de la empresa (el del asistente). */
    @Query("SELECT DISTINCT u.role.id FROM User u WHERE u.companyId = :companyId AND u.status = 'system' AND u.role IS NOT NULL")
    List<Long> systemRoleIds(Long companyId);

    /** Usuarios activos que quieren los avisos por WhatsApp y tienen teléfono, con su rol. */
    @Query("SELECT u FROM User u LEFT JOIN FETCH u.role WHERE u.companyId = :companyId AND u.status = 'active' "
            + "AND u.whatsappAlerts = true AND u.phone IS NOT NULL ORDER BY u.id")
    List<User> conAvisosWhatsapp(Long companyId);
}
