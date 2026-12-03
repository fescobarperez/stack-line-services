package com.erp_maya.security.repository;

import com.erp_maya.security.domain.User;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {

    List<User> findByCompanyId(Long companyId);

    Optional<User> findByIdAndCompanyId(Long id, Long companyId);

    Optional<User> findByCompanyIdAndEmail(Long companyId, String email);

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

    /** Usuarios activos que quieren los avisos por WhatsApp y tienen teléfono, con su rol. */
    @Query("SELECT u FROM User u LEFT JOIN FETCH u.role WHERE u.companyId = :companyId AND u.status = 'active' "
            + "AND u.whatsappAlerts = true AND u.phone IS NOT NULL ORDER BY u.id")
    List<User> conAvisosWhatsapp(Long companyId);
}
