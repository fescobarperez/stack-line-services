package com.erp_maya.accounting.repository;

import com.erp_maya.accounting.domain.JournalEntry;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;

import java.util.Optional;

@Repository
public interface JournalEntryRepository extends JpaRepository<JournalEntry, Long> {

    Page<JournalEntry> findByCompanyIdOrderByEntryDateDescAndIdDesc(Long companyId, Pageable pageable);

    Optional<JournalEntry> findByIdAndCompanyId(Long id, Long companyId);

    /** Aparta la partida mientras se reversa: dos a la vez dejarían dos espejos. */
    @Query(value = "SELECT id FROM journal_entries WHERE company_id = :companyId AND id = :id FOR UPDATE", nativeQuery = true)
    Optional<Long> lockFor(Long companyId, Long id);

    /** Las partidas que originó un documento (venta, cobro…). */
    java.util.List<JournalEntry> findByCompanyIdAndSourceTypeAndSourceId(Long companyId, String sourceType, Long sourceId);

    /** La última partida que dejó un proceso, sin contar reversiones. */
    Optional<JournalEntry> findFirstByCompanyIdAndSourceTypeAndReversesEntryIdIsNullOrderByIdDesc(Long companyId, String sourceType);

    /** Una plantilla que ya generó partidas no se borra: se desactiva. */
    boolean existsByTemplateId(Long templateId);

    /** Cuántas partidas hay en cada período de la empresa. */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.PeriodEntryCount(e.period.id, COUNT(e))
            FROM JournalEntry e
            WHERE e.companyId = :companyId AND e.period IS NOT NULL
            GROUP BY e.period.id""")
    java.util.List<com.erp_maya.accounting.dto.PeriodEntryCount> countByPeriod(Long companyId);
}
