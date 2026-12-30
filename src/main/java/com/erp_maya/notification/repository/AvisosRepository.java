package com.erp_maya.notification.repository;

import com.erp_maya.payable.domain.PurchaseInvoice;
import com.erp_maya.pos.domain.CashRegister;
import com.erp_maya.quote.domain.Quote;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Lo que consulta la campana de los módulos que no tienen su propio cálculo.
 * Solo lectura. De Salud salen conteos o el número de expediente, nunca
 * nombres de pacientes.
 */
@Repository
public interface AvisosRepository extends JpaRepository<Quote, Long> {

    // ── Caja ─────────────────────────────────────────────────────────────

    @Query("SELECT r FROM CashRegister r LEFT JOIN FETCH r.cashPoint LEFT JOIN FETCH r.branch LEFT JOIN FETCH r.user "
            + "WHERE r.companyId = :companyId AND r.status = 'open' AND r.businessDate < :hoy ORDER BY r.businessDate")
    List<CashRegister> cajasSinCerrar(Long companyId, LocalDate hoy);

    @Query("SELECT r FROM CashRegister r LEFT JOIN FETCH r.cashPoint LEFT JOIN FETCH r.branch LEFT JOIN FETCH r.user "
            + "WHERE r.companyId = :companyId AND r.status = 'closed' AND r.closedAt >= :desde "
            + "AND ABS(r.difference) > 0 AND ABS(r.difference) >= :minimo ORDER BY r.closedAt DESC")
    List<CashRegister> cierresConDiferencia(Long companyId, Instant desde, BigDecimal minimo);

    // ── Cotizaciones a clientes ──────────────────────────────────────────

    @Query("SELECT q FROM Quote q WHERE q.companyId = :companyId AND q.partyType = 'client' "
            + "AND q.status = 'prospecto' ORDER BY q.createdAt DESC")
    List<Quote> prospectos(Long companyId);

    /** Aprobadas o rechazadas por el cliente; la que ya se convirtió no necesita aviso. */
    @Query("SELECT q FROM Quote q WHERE q.companyId = :companyId AND q.partyType = 'client' "
            + "AND q.status IN ('aprobada', 'rechazada') AND q.clientDecidedAt >= :desde ORDER BY q.clientDecidedAt DESC")
    List<Quote> decididasPorCliente(Long companyId, Instant desde);

    @Query("SELECT q FROM Quote q WHERE q.companyId = :companyId AND q.partyType = 'client' "
            + "AND q.status = 'enviada' AND q.validUntil BETWEEN :hoy AND :hasta ORDER BY q.validUntil")
    List<Quote> porVencer(Long companyId, LocalDate hoy, LocalDate hasta);

    /** Cambios que pidió el cliente y nadie ha resuelto: cotización, documento, cliente, cuántos, el último y cuándo. */
    @Query("SELECT q.id, q.docNumber, q.clientName, COUNT(c), MAX(c.id), MAX(c.createdAt) "
            + "FROM QuoteChangeRequest c, Quote q WHERE q.id = c.quoteId AND c.companyId = :companyId "
            + "AND q.companyId = :companyId AND c.status = 'pendiente' "
            + "GROUP BY q.id, q.docNumber, q.clientName ORDER BY MAX(c.createdAt) DESC")
    List<Object[]> cambiosPedidos(Long companyId);

    // ── Cuentas por pagar ────────────────────────────────────────────────

    /** Facturas de proveedor con saldo que ya vencieron o vencen hasta ese día. */
    @Query("SELECT i FROM PurchaseInvoice i LEFT JOIN FETCH i.supplier WHERE i.companyId = :companyId "
            + "AND i.status <> 'paid' AND i.dueDate IS NOT NULL AND i.dueDate <= :hasta ORDER BY i.dueDate")
    List<PurchaseInvoice> facturasPorPagar(Long companyId, LocalDate hasta);

    // ── Devoluciones, traslados y conteos ────────────────────────────────

    /** Notas de crédito sin autorizar: id, documento, cliente, total, error y cuándo. El mismo criterio del contador del menú. */
    @Query("SELECT n.id, n.docNumber, n.clientName, n.total, n.felError, n.createdAt FROM CreditNote n "
            + "WHERE n.companyId = :companyId AND (n.felStatus IS NULL OR n.felStatus <> 'autorizada') "
            + "AND NOT (COALESCE(n.felStatus, '') = 'pendiente' AND n.createdAt > :reciente) ORDER BY n.createdAt DESC")
    List<Object[]> notasSinFel(Long companyId, Instant reciente);

    /** Facturas que la SAT no aceptó: id, documento, receptor, total, motivo y cuándo. Las notas de crédito tienen su aviso. */
    @Query("SELECT f.id, s.docNumber, f.receptorName, f.total, f.lastError, f.issuedAt FROM FelDocument f JOIN f.sale s "
            + "WHERE f.companyId = :companyId AND f.status = 'rechazado' AND f.dteType <> 'NCRE' ORDER BY f.issuedAt DESC")
    List<Object[]> facturasRechazadas(Long companyId);

    /** Traslados despachados que nadie ha recibido: id, documento, origen, destino, fecha y cuándo salió. */
    @Query("SELECT t.id, t.docNumber, o.name, d.name, t.transferDate, t.updatedAt FROM Transfer t "
            + "LEFT JOIN t.fromBranch o LEFT JOIN t.toBranch d "
            + "WHERE t.companyId = :companyId AND t.status = 'in_transit' ORDER BY t.transferDate, t.id")
    List<Object[]> trasladosEnTransito(Long companyId);

    /** Conteos de días anteriores que siguen abiertos: id, documento, sucursal y fecha. */
    @Query("SELECT c.id, c.docNumber, b.name, c.countDate FROM StockCount c LEFT JOIN c.branch b "
            + "WHERE c.companyId = :companyId AND c.status NOT IN ('completed', 'cancelled') AND c.countDate < :hoy "
            + "ORDER BY c.countDate, c.id")
    List<Object[]> conteosSinCerrar(Long companyId, LocalDate hoy);

    /** Conteos cerrados que ajustaron existencias: id, documento, sucursal, cuántos productos y cuándo. */
    @Query("SELECT c.id, c.docNumber, b.name, COUNT(i), c.updatedAt FROM StockCountItem i JOIN i.stockCount c LEFT JOIN c.branch b "
            + "WHERE c.companyId = :companyId AND c.status = 'completed' AND c.updatedAt >= :desde AND i.difference <> 0 "
            + "GROUP BY c.id, c.docNumber, b.name, c.updatedAt ORDER BY c.updatedAt DESC")
    List<Object[]> conteosConDiferencia(Long companyId, Instant desde);

    // ── Proyectos y bancos ───────────────────────────────────────────────

    @Query("SELECT p.id, p.code, p.name, p.endDate FROM Project p "
            + "WHERE p.companyId = :companyId AND p.status = 'open' AND p.endDate < :hoy ORDER BY p.endDate, p.id")
    List<Object[]> proyectosAtrasados(Long companyId, LocalDate hoy);

    /**
     * Cuentas activas que ya existían en `inicioMes` y no tienen conciliación
     * con estado de cuenta de `corte` en adelante: id, banco, alias y la última.
     */
    @Query("SELECT a.id, a.bankName, a.alias, MAX(r.statementDate) FROM BankAccount a "
            + "LEFT JOIN BankReconciliation r ON r.bankAccount = a "
            + "WHERE a.companyId = :companyId AND a.status = 'active' AND a.createdAt < :inicioMes "
            + "AND (a.openedDate IS NULL OR a.openedDate <= :corte) "
            + "GROUP BY a.id, a.bankName, a.alias "
            + "HAVING MAX(r.statementDate) IS NULL OR MAX(r.statementDate) < :corte ORDER BY a.bankName, a.id")
    List<Object[]> cuentasSinConciliar(Long companyId, LocalDate corte, Instant inicioMes);

    /** La última conciliación de cada cuenta, si no cuadró: id, banco, alias, moneda, diferencia, estado de cuenta y cuándo. */
    @Query("SELECT r.id, a.bankName, a.alias, a.currency, r.difference, r.statementDate, r.createdAt "
            + "FROM BankReconciliation r JOIN r.bankAccount a "
            + "WHERE r.companyId = :companyId AND a.status = 'active' AND r.difference <> 0 "
            + "AND r.id = (SELECT MAX(x.id) FROM BankReconciliation x WHERE x.bankAccount = a) ORDER BY r.createdAt DESC")
    List<Object[]> conciliacionesConDiferencia(Long companyId);

    /** Paquetes activos con sesiones sin usar que vencen en el rango: id, paquete, expediente, sesiones y vencimiento. */
    @Query("SELECT p.id, p.name, e.recordNumber, p.sessionsTotal - p.sessionsUsed, p.expiresOn FROM PatientPackage p, Patient e "
            + "WHERE e.id = p.patientId AND p.companyId = :companyId AND e.companyId = :companyId AND p.status = 'activo' "
            + "AND p.sessionsUsed < p.sessionsTotal AND p.expiresOn BETWEEN :hoy AND :hasta ORDER BY p.expiresOn, p.id")
    List<Object[]> paquetesPorVencer(Long companyId, LocalDate hoy, LocalDate hasta);

    // ── Salud: cantidad, el primero y el más reciente ────────────────────

    @Query("SELECT COUNT(a), MIN(a.startsAt), MAX(a.createdAt) FROM Appointment a "
            + "WHERE a.companyId = :companyId AND a.status = 'solicitada' AND a.startsAt >= :ahora")
    List<Object[]> citasPorConfirmar(Long companyId, Instant ahora);

    @Query("SELECT COUNT(a), MIN(a.startsAt) FROM Appointment a "
            + "WHERE a.companyId = :companyId AND a.status IN ('solicitada', 'confirmada') "
            + "AND a.reminderStatus = 'fallido' AND a.startsAt >= :ahora")
    List<Object[]> recordatoriosFallidos(Long companyId, Instant ahora);

    @Query("SELECT COUNT(f), MAX(f.feelingAt) FROM FollowUp f, ClinicalCase c WHERE c.id = f.caseId "
            + "AND f.companyId = :companyId AND c.status = 'abierto' AND f.status = 'pendiente' AND f.feeling = 'peor'")
    List<Object[]> pacientesPeor(Long companyId);

    @Query("SELECT COUNT(f), MIN(f.dueOn) FROM FollowUp f, ClinicalCase c WHERE c.id = f.caseId "
            + "AND f.companyId = :companyId AND c.status = 'abierto' AND f.status = 'pendiente' AND f.dueOn < :hoy")
    List<Object[]> controlesVencidos(Long companyId, LocalDate hoy);
}
