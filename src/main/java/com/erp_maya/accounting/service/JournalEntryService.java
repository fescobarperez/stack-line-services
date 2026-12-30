package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.domain.JournalEntryLine;
import com.erp_maya.accounting.dto.JournalEntryDtos;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.costcenter.domain.CostCenter;
import com.erp_maya.costcenter.repository.CostCenterRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;

@Singleton
public class JournalEntryService {

    private final JournalEntryRepository entries;
    private final AccountRepository accounts;
    private final CostCenterRepository costCenters;
    private final PeriodGuard periods;
    private final PostingService posting;
    private final TenantContext tenant;

    public JournalEntryService(JournalEntryRepository entries, AccountRepository accounts,
                               CostCenterRepository costCenters, PeriodGuard periods, PostingService posting,
                               TenantContext tenant) {
        this.entries = entries;
        this.accounts = accounts;
        this.costCenters = costCenters;
        this.periods = periods;
        this.posting = posting;
        this.tenant = tenant;
    }

    @Transactional
    public Page<JournalEntryDtos.Response> list(Pageable pageable) {
        return entries.findByCompanyIdOrderByEntryDateDescAndIdDesc(tenant.getCompanyId(), pageable)
                .map(JournalEntryService::toResponse);
    }

    @Transactional
    public JournalEntryDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    private JournalEntry find(Long id) {
        return entries.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Póliza " + id + " no encontrada"));
    }

    /**
     * Deshace una partida manual: queda anulada y se asienta su espejo con fecha de hoy.
     *
     * Solo las manuales. La de una venta o un cobro es consecuencia de su documento:
     * reversarla aquí dejaría la venta viva y sin partida. Se deshace anulando el
     * documento, que además devuelve la existencia o el saldo.
     */
    @Transactional
    public JournalEntryDtos.Response reverse(Long id, String reason) {
        entries.lockFor(tenant.getCompanyId(), id);
        JournalEntry orig = find(id);
        if (orig.getReversesEntryId() != null) {
            throw new IllegalStateException("El comprobante #" + id + " ya es la reversión del #" + orig.getReversesEntryId()
                    + ". Si hace falta, registra la partida de nuevo.");
        }
        if (!MANUAL.equals(orig.getEntryType()) || orig.getSourceType() != null) {
            String origen = orig.getSourceType() != null ? orig.getSourceType() : "";
            throw new IllegalStateException("El comprobante #" + id + " lo generó el ERP. " + switch (origen) {
                case "bank_transfer", "bank_movement" -> "Registra el movimiento contrario en Bancos y Cuentas.";
                case "cash_shift" -> "Es la diferencia de un cierre de caja. Si no iba, corrígela con una partida manual al revés.";
                case "project_cost" -> "Borra el gasto en su proyecto: la partida y el banco se devuelven solos.";
                case "product_load" -> "Es la existencia inicial de una carga del catálogo. Corrige las existencias con un ajuste o un conteo físico y el libro se corrige solo.";
                case "bank_opening" -> "Si ese saldo inicial no iba, corrígelo con una partida manual al revés.";
                case "payroll", "asset_depreciation", "asset_disposal" -> "Si algo no iba, corrígelo con una partida manual al revés.";
                default -> "Anula el documento que lo originó y se reversa solo.";
            });
        }
        return toResponse(posting.reverse(id, reason));
    }

    private static final String MANUAL = "manual";

    @Transactional
    public JournalEntryDtos.Response create(JournalEntryDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        if (PostingService.CLOSING.equalsIgnoreCase(req.entryType())) {
            throw new IllegalStateException("La partida de cierre la genera el cierre del ejercicio "
                    + "(Contabilidad → Períodos contables).");
        }

        JournalEntry entry = new JournalEntry();
        entry.setCompanyId(companyId);
        entry.setEntryDate(req.entryDate());
        entry.setEntryType(req.entryType() != null ? req.entryType() : MANUAL);
        entry.setDescription(req.description());
        entry.setReference(req.reference());
        entry.setSourceType(req.sourceType());

        // El período lo decide la fecha. Si además piden uno, tiene que ser ese.
        AccountingPeriod period = periods.openForManual(req.entryDate(), companyId);
        if (req.periodId() != null && !req.periodId().equals(period.getId())) {
            throw new IllegalStateException("La fecha " + PeriodGuard.DIA.format(req.entryDate()) + " es de "
                    + period.getName() + ", no del período elegido. Cambia la fecha o el período.");
        }
        entry.setPeriod(period);

        BigDecimal totalDebit = BigDecimal.ZERO;
        BigDecimal totalCredit = BigDecimal.ZERO;
        for (JournalEntryDtos.LineRequest lr : req.lines()) {
            Account account = accounts.findByIdAndCompanyId(lr.accountId(), companyId)
                    .map(AccountStatusRules::exigirHabilitada)
                    .orElseThrow(() -> new ResourceNotFoundException("Cuenta " + lr.accountId() + " no encontrada"));
            BigDecimal debit = lr.debit() != null ? lr.debit() : BigDecimal.ZERO;
            BigDecimal credit = lr.credit() != null ? lr.credit() : BigDecimal.ZERO;

            JournalEntryLine line = new JournalEntryLine();
            line.setAccount(account);
            line.setDebit(debit);
            line.setCredit(credit);
            line.setDescription(lr.description() == null || lr.description().isBlank() ? null : lr.description().trim());
            line.setCostCenterId(centro(lr.costCenterId()));
            entry.addLine(line);
            totalDebit = totalDebit.add(debit);
            totalCredit = totalCredit.add(credit);
        }

        if (totalDebit.compareTo(totalCredit) != 0) {
            throw new IllegalStateException("La póliza no cuadra: debe (" + totalDebit
                    + ") != haber (" + totalCredit + ").");
        }

        entry.setTotalDebit(totalDebit);
        entry.setTotalCredit(totalCredit);
        entry.setStatus("posted");
        return toResponse(entries.save(entry));
    }

    /** Un centro de la empresa y activo: el desactivado ya no recibe movimientos. */
    private Long centro(Long id) {
        if (id == null) return null;
        CostCenter c = costCenters.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Centro de costo " + id + " no encontrado"));
        if (Boolean.FALSE.equals(c.getActive())) {
            throw new IllegalStateException("El centro de costo " + c.getCode() + " · " + c.getName() + " está desactivado.");
        }
        return id;
    }

    private static JournalEntryDtos.Response toResponse(JournalEntry e) {
        var lines = e.getLines().stream().map(l -> new JournalEntryDtos.LineResponse(
                l.getId(), l.getAccount() != null ? l.getAccount().getId() : null,
                l.getAccount() != null ? l.getAccount().getCode() : null,
                l.getAccount() != null ? l.getAccount().getName() : null,
                l.getDebit(), l.getCredit(), l.getDescription(), l.getCostCenterId())).toList();
        return new JournalEntryDtos.Response(e.getId(),
                e.getPeriod() != null ? e.getPeriod().getId() : null,
                e.getEntryDate(), e.getEntryType(), e.getDescription(), e.getReference(),
                e.getSourceType(), e.getTotalDebit(), e.getTotalCredit(), e.getStatus(),
                e.getReversesEntryId(), lines);
    }
}
