package com.erp_maya.budget.repository;

import com.erp_maya.budget.domain.Budget;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BudgetRepository extends JpaRepository<Budget, Long> {

    List<Budget> findByCompanyIdOrderByYearDesc(Long companyId);

    Optional<Budget> findByIdAndCompanyId(Long id, Long companyId);

    /** Uno por año (uq_budgets_year). */
    Optional<Budget> findByCompanyIdAndYear(Long companyId, Integer year);

    /** Los años cuyos presupuestos tienen alguna línea en esta cuenta contable. */
    @Query("""
            SELECT DISTINCT l.budget.year FROM BudgetLine l
            WHERE l.companyId = :companyId AND l.accountCode = :code
            ORDER BY l.budget.year""")
    List<Integer> findYearsUsingAccount(Long companyId, String code);
}
