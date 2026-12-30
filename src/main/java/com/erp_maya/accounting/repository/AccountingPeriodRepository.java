package com.erp_maya.accounting.repository;

import com.erp_maya.accounting.domain.AccountingPeriod;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public interface AccountingPeriodRepository extends JpaRepository<AccountingPeriod, Long> {

    List<AccountingPeriod> findByCompanyIdOrderByStartDateDesc(Long companyId);

    Optional<AccountingPeriod> findByIdAndCompanyId(Long id, Long companyId);

    /**
     * El estado del período, con la fila tomada en compartido: varias partidas
     * entran a la vez, pero quien quiera cerrarlo espera a que terminen.
     */
    @Query(value = "SELECT status FROM accounting_periods WHERE id = :id FOR SHARE", nativeQuery = true)
    Optional<String> lockForEntry(Long id);

    /** Toma los períodos de la empresa para cerrar o reabrir: nadie asienta ni cierra otro mientras tanto. */
    @Query(value = "SELECT id FROM accounting_periods WHERE company_id = :companyId ORDER BY id FOR UPDATE",
            nativeQuery = true)
    List<Long> lockForClosing(Long companyId);

    // ── Pendientes que revisa el cierre: cada consulta nombra los que encuentra ──

    /** Partidas en borrador o cuyos débitos y créditos no suman lo mismo. */
    @Query(value = """
            SELECT '#' || e.id FROM journal_entries e
            LEFT JOIN journal_entry_lines l ON l.entry_id = e.id
            WHERE e.company_id = :companyId AND e.entry_date BETWEEN :desde AND :hasta
            GROUP BY e.id, e.status
            HAVING e.status = 'draft' OR COALESCE(SUM(l.debit), 0) <> COALESCE(SUM(l.credit), 0)
            ORDER BY e.id""", nativeQuery = true)
    List<String> brokenEntries(Long companyId, LocalDate desde, LocalDate hasta);

    /** Turnos de caja del período, o de antes, que siguen abiertos. */
    @Query(value = """
            SELECT p.name || ' (' || to_char(r.business_date, 'DD/MM/YYYY') || ')'
            FROM cash_registers r JOIN cash_points p ON p.id = r.cash_point_id
            WHERE r.company_id = :companyId AND r.status = 'open' AND r.business_date <= :hasta
            ORDER BY r.business_date, r.id""", nativeQuery = true)
    List<String> openShifts(Long companyId, LocalDate hasta);

    /** Documentos de venta vigentes del período que no generaron partida. */
    @Query(value = """
            SELECT COALESCE(s.fiscal_number, s.doc_number) FROM sales s
            WHERE s.company_id = :companyId AND s.status <> 'cancelled' AND s.total <> 0
              AND CAST(s.sale_date AT TIME ZONE 'America/Guatemala' AS DATE) BETWEEN :desde AND :hasta
              AND NOT EXISTS (SELECT 1 FROM journal_entries e
                  WHERE e.company_id = s.company_id AND e.source_type = 'sale' AND e.source_id = s.id)
            ORDER BY s.sale_date, s.id""", nativeQuery = true)
    List<String> salesWithoutEntry(Long companyId, LocalDate desde, LocalDate hasta);

    /** Cobros del período que no generaron partida. */
    @Query(value = """
            SELECT COALESCE(p.receipt_number, '#' || p.id) FROM payments p
            WHERE p.company_id = :companyId AND p.amount <> 0 AND p.payment_date BETWEEN :desde AND :hasta
              AND NOT EXISTS (SELECT 1 FROM journal_entries e
                  WHERE e.company_id = p.company_id AND e.source_type = 'payment' AND e.source_id = p.id)
            ORDER BY p.payment_date, p.id""", nativeQuery = true)
    List<String> paymentsWithoutEntry(Long companyId, LocalDate desde, LocalDate hasta);

    /** Documentos del período que la SAT todavía no certifica. */
    @Query(value = """
            SELECT COALESCE(s.doc_number, '#' || f.id) FROM fel_documents f
            LEFT JOIN sales s ON s.id = f.sale_id
            WHERE f.company_id = :companyId AND LOWER(f.status) NOT IN ('autorizado', 'anulado')
              AND COALESCE(s.status, '') <> 'cancelled'
              AND CAST(COALESCE(s.sale_date, f.created_at) AT TIME ZONE 'America/Guatemala' AS DATE)
                  BETWEEN :desde AND :hasta
            ORDER BY f.id""", nativeQuery = true)
    List<String> uncertifiedDocuments(Long companyId, LocalDate desde, LocalDate hasta);

    /** Cuentas bancarias activas sin una conciliación cuadrada al fin del período o después. */
    @Query(value = """
            SELECT COALESCE(NULLIF(b.alias, ''), b.bank_name, b.account_code) FROM bank_accounts b
            WHERE b.company_id = :companyId AND b.status = 'active'
              AND COALESCE(b.opened_date, CAST(b.created_at AT TIME ZONE 'America/Guatemala' AS DATE)) <= :hasta
              AND NOT EXISTS (SELECT 1 FROM bank_reconciliations r
                  WHERE r.bank_account_id = b.id AND r.status = 'reconciled' AND r.statement_date >= :hasta)
            ORDER BY b.id""", nativeQuery = true)
    List<String> unreconciledBanks(Long companyId, LocalDate hasta);
}
