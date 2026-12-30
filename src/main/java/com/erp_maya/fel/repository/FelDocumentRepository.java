package com.erp_maya.fel.repository;

import com.erp_maya.fel.domain.FelDocument;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Repository
public interface FelDocumentRepository extends JpaRepository<FelDocument, Long> {

    Page<FelDocument> findByCompanyIdOrderByIdDesc(Long companyId, Pageable pageable);

    Optional<FelDocument> findByIdAndCompanyId(Long id, Long companyId);

    /** Los DTE de una venta, el más reciente primero. */
    List<FelDocument> findBySaleIdAndCompanyIdOrderByIdDesc(Long saleId, Long companyId);

    /** Los que ya toca enviar y nadie está enviando. */
    @Query("SELECT f FROM FelDocument f WHERE f.status = 'pendiente' AND f.nextAttemptAt <= :ahora "
            + "AND (f.sendingUntil IS NULL OR f.sendingUntil < :ahora) ORDER BY f.nextAttemptAt")
    List<FelDocument> findDue(Instant ahora, Pageable pageable);

    /** Lo reserva para enviarlo. 0 si ya no está pendiente o si otro lo tiene. */
    @Query("UPDATE FelDocument f SET f.sendingUntil = :hasta, f.attempts = f.attempts + 1 "
            + "WHERE f.id = :id AND f.status = 'pendiente' AND (f.sendingUntil IS NULL OR f.sendingUntil < :ahora)")
    int claim(Long id, Instant ahora, Instant hasta);

    @Query("UPDATE FelDocument f SET f.status = 'anulado', f.annulledAt = :ahora, f.annulReason = :motivo, f.annulmentXml = :xml WHERE f.id = :id")
    int markAnnulled(Long id, Instant ahora, String motivo, @Nullable String xml);

    /** Se anuló la venta antes de certificarla. 0 si se está enviando, o si no se sabe si ya se certificó. */
    @Query("UPDATE FelDocument f SET f.status = 'descartado', f.annulledAt = :ahora, f.annulReason = :motivo, f.nextAttemptAt = NULL "
            + "WHERE f.id = :id AND (f.status = 'rechazado' OR (f.status = 'pendiente' AND f.unanswered = false "
            + "AND (f.sendingUntil IS NULL OR f.sendingUntil < :ahora)))")
    int discard(Long id, Instant ahora, String motivo);

    /** Los que quedarían sin poder certificarse si la empresa cambia de ambiente. */
    long countByCompanyIdAndStatusIn(Long companyId, List<String> statuses);

    /** Documentos certificados desde una fecha (límite FEL del plan). */
    long countByCompanyIdAndCertifiedAtGreaterThanEquals(Long companyId, Instant from);

    /** Certificados en {@code [from, to)} (uso y costos por mes). */
    long countByCompanyIdAndCertifiedAtGreaterThanEqualsAndCertifiedAtLessThan(Long companyId, Instant from, Instant to);
}
