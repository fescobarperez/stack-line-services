package com.erp_maya.accounting.repository;

import com.erp_maya.accounting.domain.PostingRule;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface PostingRuleRepository extends JpaRepository<PostingRule, Long> {

    List<PostingRule> findByCompanyId(Long companyId);

    Optional<PostingRule> findByCompanyIdAndUseCase(Long companyId, String useCase);

    boolean existsByTemplateId(Long templateId);

    /** Bloquea la asociación de un caso: dos registros a la vez del mismo caso van uno detrás del otro. */
    @Query(value = "SELECT id FROM posting_rules WHERE company_id = :companyId AND use_case = :useCase FOR UPDATE",
            nativeQuery = true)
    List<Long> lockForCase(Long companyId, String useCase);
}
