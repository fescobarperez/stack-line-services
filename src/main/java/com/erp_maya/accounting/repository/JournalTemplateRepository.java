package com.erp_maya.accounting.repository;

import com.erp_maya.accounting.domain.JournalTemplate;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface JournalTemplateRepository extends JpaRepository<JournalTemplate, Long> {

    List<JournalTemplate> findByCompanyId(Long companyId);

    Optional<JournalTemplate> findByIdAndCompanyId(Long id, Long companyId);

    boolean existsByCompanyIdAndUseCase(Long companyId, String useCase);

    /** Las plantillas con alguna línea en esta cuenta, activas o no. */
    @Query("""
            SELECT t FROM JournalTemplate t
            WHERE EXISTS (SELECT 1 FROM JournalTemplateLine l WHERE l.template = t AND l.account.id = :accountId)
            ORDER BY t.name""")
    List<JournalTemplate> findUsingAccount(Long accountId);
}
