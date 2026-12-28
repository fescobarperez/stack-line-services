package com.erp_maya.bank.repository;

import com.erp_maya.bank.domain.BankMovement;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Repository
public interface BankMovementRepository extends JpaRepository<BankMovement, Long> {

    List<BankMovement> findByCompanyIdAndBankAccountIdOrderByMovementDateDescAndIdDesc(Long companyId, Long bankAccountId);

    boolean existsByBankAccountId(Long bankAccountId);

    /** Lo que una venta o una nota de crédito movió en los bancos. */
    List<BankMovement> findByCompanyIdAndSaleId(Long companyId, Long saleId);

    /** Lo que se movió después de una fecha: restado del saldo de hoy, da el que había ese día. */
    @Query("""
            SELECT COALESCE(SUM(m.amount), 0) FROM BankMovement m
            WHERE m.companyId = :companyId AND m.bankAccount.id = :accountId AND m.movementDate > :date""")
    BigDecimal sumAfter(Long companyId, Long accountId, LocalDate date);

    /** Marca como conciliado todo lo de la cuenta hasta esa fecha, incluida. */
    @Query("""
            UPDATE BankMovement m SET m.reconciled = TRUE
            WHERE m.companyId = :companyId AND m.bankAccount.id = :accountId
              AND m.movementDate <= :date AND m.reconciled = FALSE""")
    long reconcileUntil(Long companyId, Long accountId, LocalDate date);
}
