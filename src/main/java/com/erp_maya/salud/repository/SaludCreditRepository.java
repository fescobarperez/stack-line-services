package com.erp_maya.salud.repository;

import com.erp_maya.salud.domain.SaludCredit;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Repository
public interface SaludCreditRepository extends JpaRepository<SaludCredit, Long> {

    List<SaludCredit> findByPatientIdAndCompanyIdOrderByCreatedAtDesc(Long patientId, Long companyId);

    List<SaludCredit> findByChargeId(Long chargeId);

    /** Los que dejó una factura (anticipo) o una nota de crédito (devuelto). */
    List<SaludCredit> findByCompanyIdAndSaleId(Long companyId, Long saleId);

    /** Movimientos de un tipo en el periodo (reportes: anticipos recibidos). */
    List<SaludCredit> findByCompanyIdAndKindAndCreatedAtGreaterThanEqualsAndCreatedAtLessThan(
            Long companyId, String kind, Instant desde, Instant hasta);

    /** Saldo del anticipo: la suma de los movimientos (nunca negativa, lo cuida SaludBillingService). */
    @Query(value = "SELECT COALESCE(SUM(amount), 0) FROM salud_credits WHERE patient_id = :patientId AND company_id = :companyId",
           nativeQuery = true)
    BigDecimal balance(Long patientId, Long companyId);

    /**
     * Bloquea a los pacientes hasta el fin de la transacción, para que dos
     * cobros a la vez no gasten el mismo saldo a favor.
     */
    @Query(value = "SELECT id FROM salud_patients WHERE company_id = :companyId AND id IN (:ids) ORDER BY id FOR UPDATE",
           nativeQuery = true)
    List<Long> bloquear(Long companyId, List<Long> ids);
}

