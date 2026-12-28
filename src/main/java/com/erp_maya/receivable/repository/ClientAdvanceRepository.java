package com.erp_maya.receivable.repository;

import com.erp_maya.receivable.domain.ClientAdvance;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface ClientAdvanceRepository extends JpaRepository<ClientAdvance, Long> {

    List<ClientAdvance> findByCompanyIdAndClientId(Long companyId, Long clientId);

    List<ClientAdvance> findByCompanyIdAndSaleId(Long companyId, Long saleId);

    /** [ saleId, clientId, lo aplicado ] de cada factura que usó un anticipo. */
    @Query("SELECT a.saleId, a.clientId, -SUM(a.amount) FROM ClientAdvance a WHERE a.companyId = :companyId "
            + "AND a.saleId IS NOT NULL GROUP BY a.saleId, a.clientId HAVING SUM(a.amount) <> 0")
    List<Object[]> appliedBySale(Long companyId);

    /** Aparta al cliente para que dos facturas a la vez no usen el mismo anticipo. */
    @Query(value = "SELECT id FROM clients WHERE company_id = :companyId AND id = :clientId FOR UPDATE", nativeQuery = true)
    Optional<Long> lockClient(Long companyId, Long clientId);
}
