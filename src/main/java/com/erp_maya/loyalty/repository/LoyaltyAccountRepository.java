package com.erp_maya.loyalty.repository;

import com.erp_maya.loyalty.domain.LoyaltyAccount;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface LoyaltyAccountRepository extends JpaRepository<LoyaltyAccount, Long> {

    /** Con su cliente: el nombre y el contacto salen de la ficha. `clientId` nulo = todas. */
    @Query("SELECT a FROM LoyaltyAccount a LEFT JOIN FETCH a.client c WHERE a.companyId = :companyId "
            + "AND (:clientId IS NULL OR c.id = :clientId) ORDER BY a.id")
    List<LoyaltyAccount> listar(Long companyId, @Nullable Long clientId);

    Optional<LoyaltyAccount> findFirstByCompanyIdAndClientIdOrderById(Long companyId, Long clientId);

    boolean existsByCompanyIdAndMemberCode(Long companyId, String memberCode);

    /** Bloquea la cuenta del cliente hasta que termine la transacción y devuelve su id. */
    @Query(value = "SELECT id FROM loyalty_accounts WHERE company_id = :companyId AND client_id = :clientId "
            + "ORDER BY id LIMIT 1 FOR UPDATE", nativeQuery = true)
    Optional<Long> lockByClient(Long companyId, Long clientId);

    @Query(value = "SELECT id FROM loyalty_accounts WHERE company_id = :companyId AND id = :id FOR UPDATE", nativeQuery = true)
    Optional<Long> lockFor(Long companyId, Long id);

    /** Cuentas con puntos y sin actividad desde antes de `limite`, bloqueadas. */
    @Query(value = "SELECT id FROM loyalty_accounts WHERE company_id = :companyId AND points_balance > 0 "
            + "AND last_activity_date < :limite ORDER BY id FOR UPDATE", nativeQuery = true)
    List<Long> lockInactivas(Long companyId, LocalDate limite);

    Optional<LoyaltyAccount> findByIdAndCompanyId(Long id, Long companyId);
}
