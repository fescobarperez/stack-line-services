package com.erp_maya.loyalty.repository;

import com.erp_maya.loyalty.domain.LoyaltyMovement;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.List;

@Repository
public interface LoyaltyMovementRepository extends JpaRepository<LoyaltyMovement, Long> {

    List<LoyaltyMovement> findByCompanyIdAndAccountIdOrderByIdDesc(Long companyId, Long accountId);

    /** Los más recientes de toda la empresa, con su cuenta. */
    @Query(value = "SELECT m FROM LoyaltyMovement m JOIN FETCH m.account WHERE m.companyId = :companyId ORDER BY m.id DESC",
           countQuery = "SELECT COUNT(m) FROM LoyaltyMovement m WHERE m.companyId = :companyId")
    Page<LoyaltyMovement> recientes(Long companyId, Pageable pageable);
}
