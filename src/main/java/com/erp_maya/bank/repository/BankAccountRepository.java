package com.erp_maya.bank.repository;

import com.erp_maya.bank.domain.BankAccount;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

@Repository
public interface BankAccountRepository extends JpaRepository<BankAccount, Long> {

    List<BankAccount> findByCompanyId(Long companyId);

    Optional<BankAccount> findByIdAndCompanyId(Long id, Long companyId);

    /** Las cuentas bancarias que usan esta cuenta contable. */
    List<BankAccount> findByGlAccountId(Long glAccountId);

    boolean existsByCompanyIdAndAccountCode(Long companyId, String accountCode);

    Optional<BankAccount> findByCompanyIdAndReceivesCardTrue(Long companyId);

    Optional<BankAccount> findByCompanyIdAndReceivesTransferTrue(Long companyId);

    /** Solo una cuenta recibe la tarjeta: antes de dársela a otra se le quita a la que la tenía. */
    @Query("UPDATE BankAccount a SET a.receivesCard = FALSE WHERE a.companyId = :companyId AND a.id <> :except AND a.receivesCard = TRUE")
    long clearCard(Long companyId, Long except);

    @Query("UPDATE BankAccount a SET a.receivesTransfer = FALSE WHERE a.companyId = :companyId AND a.id <> :except AND a.receivesTransfer = TRUE")
    long clearTransfer(Long companyId, Long except);

    /**
     * Aparta las cuentas antes de cambiar su saldo: dos movimientos al mismo tiempo
     * leían el mismo saldo y uno de los dos se perdía. Siempre en orden de id, para
     * que dos transferencias cruzadas no se esperen entre sí.
     */
    @Query(value = "SELECT id FROM bank_accounts WHERE company_id = :companyId AND id IN (:ids) ORDER BY id FOR UPDATE",
           nativeQuery = true)
    List<Long> lockFor(Long companyId, List<Long> ids);
}
