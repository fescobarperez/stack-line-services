package com.erp_maya.accounting.repository;

import com.erp_maya.accounting.domain.JournalEntryLine;
import com.erp_maya.accounting.dto.AccountAggregate;
import com.erp_maya.accounting.dto.AccountMonthAggregate;
import com.erp_maya.accounting.dto.LedgerLineRow;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

@Repository
public interface JournalEntryLineRepository extends JpaRepository<JournalEntryLine, Long> {

    /** Suma débitos y créditos por cuenta de todas las pólizas. */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.AccountAggregate(
                       l.account.id, l.account.code, l.account.name, l.account.normalBalance,
                       SUM(l.debit), SUM(l.credit))
            FROM JournalEntryLine l
            WHERE l.companyId = :companyId
            GROUP BY l.account.id, l.account.code, l.account.name, l.account.normalBalance
            ORDER BY l.account.code""")
    List<AccountAggregate> aggregateByAccount(Long companyId);

    /**
     * Suma débitos y créditos por cuenta de las pólizas entre dos fechas, ambas
     * incluidas. Se filtra por fecha y no por el período de la póliza: los saldos
     * de apertura van por fecha, y una póliza sin período no puede desaparecer.
     */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.AccountAggregate(
                       l.account.id, l.account.code, l.account.name, l.account.normalBalance,
                       SUM(l.debit), SUM(l.credit))
            FROM JournalEntryLine l
            WHERE l.companyId = :companyId AND l.entry.entryDate BETWEEN :desde AND :hasta
            GROUP BY l.account.id, l.account.code, l.account.name, l.account.normalBalance
            ORDER BY l.account.code""")
    List<AccountAggregate> aggregateByAccountBetween(Long companyId, LocalDate desde, LocalDate hasta);

    /** Suma débitos/créditos por cuenta de las pólizas ANTES de una fecha (saldos acumulados). */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.AccountAggregate(
                       l.account.id, l.account.code, l.account.name, l.account.normalBalance,
                       SUM(l.debit), SUM(l.credit))
            FROM JournalEntryLine l
            WHERE l.companyId = :companyId AND l.entry.entryDate < :date
            GROUP BY l.account.id, l.account.code, l.account.name, l.account.normalBalance
            ORDER BY l.account.code""")
    List<AccountAggregate> aggregateByAccountBeforeDate(Long companyId, LocalDate date);

    /**
     * Lo mismo entre dos fechas, solo de las partidas de cierre del ejercicio
     * ({@code closing = true}) o de todas las demás ({@code false}). El cierre deja en
     * cero las cuentas de resultados: contarlo borraría el estado de resultados del año.
     */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.AccountAggregate(
                       l.account.id, l.account.code, l.account.name, l.account.normalBalance,
                       SUM(l.debit), SUM(l.credit))
            FROM JournalEntryLine l
            WHERE l.companyId = :companyId AND l.entry.entryDate BETWEEN :desde AND :hasta
              AND (CASE WHEN l.entry.entryType = 'closing' THEN TRUE ELSE FALSE END) = :closing
            GROUP BY l.account.id, l.account.code, l.account.name, l.account.normalBalance
            ORDER BY l.account.code""")
    List<AccountAggregate> aggregateByClosing(Long companyId, LocalDate desde, LocalDate hasta, boolean closing);

    /**
     * Débitos y créditos por cuenta y mes entre dos fechas (el real de los
     * presupuestos), sin la partida que cierra el ejercicio.
     */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.AccountMonthAggregate(
                       l.account.id, l.costCenterId, MONTH(l.entry.entryDate), l.entry.status,
                       SUM(l.debit), SUM(l.credit))
            FROM JournalEntryLine l
            WHERE l.companyId = :companyId AND l.entry.entryDate BETWEEN :desde AND :hasta
              AND COALESCE(l.entry.entryType, '') <> 'closing'
            GROUP BY l.account.id, l.costCenterId, MONTH(l.entry.entryDate), l.entry.status""")
    List<AccountMonthAggregate> aggregateByAccountAndMonth(Long companyId, LocalDate desde, LocalDate hasta);

    /** Movimientos (líneas de póliza) de una cuenta, ordenados por fecha. */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.LedgerLineRow(
                       l.entry.entryDate, l.entry.reference, l.entry.description, l.debit, l.credit)
            FROM JournalEntryLine l
            WHERE l.companyId = :companyId AND l.account.id = :accountId
            ORDER BY l.entry.entryDate, l.entry.id""")
    List<LedgerLineRow> movementsForAccount(Long companyId, Long accountId);

    /** Movimientos de una cuenta entre dos fechas, ambas incluidas. */
    @Query("""
            SELECT new com.erp_maya.accounting.dto.LedgerLineRow(
                       l.entry.entryDate, l.entry.reference, l.entry.description, l.debit, l.credit)
            FROM JournalEntryLine l
            WHERE l.companyId = :companyId AND l.account.id = :accountId
              AND l.entry.entryDate BETWEEN :desde AND :hasta
            ORDER BY l.entry.entryDate, l.entry.id""")
    List<LedgerLineRow> movementsForAccountBetween(Long companyId, Long accountId, LocalDate desde, LocalDate hasta);

    /** Cuántos movimientos tiene la cuenta. Con alguno, no se borra. */
    long countByAccountId(Long accountId);
}
