package com.erp_maya.project.service;

import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.service.CashAccountService;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.bank.domain.BankMovement;
import com.erp_maya.bank.dto.BankDtos;
import com.erp_maya.bank.repository.BankMovementRepository;
import com.erp_maya.bank.service.BankService;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.domain.ProjectCost;
import com.erp_maya.project.dto.ProjectDtos;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * El gasto que se anota a mano en un proyecto llega a contabilidad.
 *
 * Bajaba el margen del proyecto y ahí se quedaba. Quien lo anota dice de dónde salió el
 * dinero: de una caja o de un banco deja su partida (y su movimiento). La mano de obra
 * de la planilla, o lo que ya tiene su partida, se marca «registrado» y no se repite.
 */
@Singleton
public class ProjectExpenseService {

    static final String CAJA = "caja";
    static final String BANCO = "banco";
    static final String REGISTRADO = "registrado";
    private static final String ORIGEN = "project_cost";

    /** El monto de la plantilla que le toca a cada tipo de gasto. */
    private static final Map<String, String> POR_TIPO =
            Map.of("labor", "mano_obra", "material", "material", "purchase", "compra", "other", "otros");

    private final PostingService posting;
    private final JournalEntryRepository entries;
    private final CashAccountService cash;
    private final BankService banks;
    private final BankMovementRepository movements;

    public ProjectExpenseService(PostingService posting, JournalEntryRepository entries, CashAccountService cash,
                                 BankService banks, BankMovementRepository movements) {
        this.posting = posting;
        this.entries = entries;
        this.cash = cash;
        this.banks = banks;
        this.movements = movements;
    }

    /** Deja la partida del gasto ya guardado y, si salió del banco, su movimiento. */
    @Transactional
    public void contabilizar(Project p, ProjectCost c, ProjectDtos.CostRequest req) {
        String origen = req.paidWith().trim().toLowerCase();
        if (!List.of(CAJA, BANCO, REGISTRADO).contains(origen)) {
            throw new IllegalStateException("No se reconoce de dónde salió el dinero: usa caja, banco o registrado.");
        }
        c.setPaidWith(origen);
        if (REGISTRADO.equals(origen)) return;
        if (c.getAmount().signum() <= 0) throw new IllegalStateException("El gasto debe ser mayor que cero.");
        if (c.getCostDate().isAfter(LocalDate.now())) {
            throw new IllegalStateException("Ese gasto es de una fecha que no ha llegado: anótalo el día que se pague.");
        }

        String ref = p.getCode();
        String texto = "Gasto " + ref + (c.getDescription() == null || c.getDescription().isBlank() ? "" : " · " + c.getDescription().trim());
        LocalDate fecha = posting.dateFor(c.getCostDate());
        Long cuenta;
        if (BANCO.equals(origen)) {
            if (req.bankAccountId() == null) throw new IllegalStateException("Elige de qué cuenta bancaria salió el dinero.");
            BigDecimal sale = banks.amountFor(req.bankAccountId(), c.getAmount(), req.bankAmount());
            c.setBankMovementId(banks.addMovement(req.bankAccountId(), new BankDtos.MovementRequest(sale.negate(),
                    BankMovement.RETIRO, texto, ref, c.getCostDate())).id());
            cuenta = banks.glAccountFor(req.bankAccountId());
        } else {
            cash.require(PostingCase.PROYECTO_GASTO, req.cashAccountId());
            cuenta = req.cashAccountId();
        }

        Map<String, BigDecimal> montos = new HashMap<>(Map.of("mano_obra", BigDecimal.ZERO, "material", BigDecimal.ZERO,
                "compra", BigDecimal.ZERO, "otros", BigDecimal.ZERO));
        montos.put("gasto", c.getAmount());
        montos.put(POR_TIPO.get(c.getSource()), c.getAmount());
        posting.postCase(PostingCase.PROYECTO_GASTO, ORIGEN, c.getId(), fecha, texto, ref, null, montos, cuenta, p.getCostCenterId());
    }

    /** Antes de borrar el gasto: reversa su partida y le devuelve al banco lo que salió. */
    @Transactional
    public void deshacer(ProjectCost c) {
        if (c.getPaidWith() == null || REGISTRADO.equals(c.getPaidWith())) return;
        for (JournalEntry e : List.copyOf(entries.findByCompanyIdAndSourceTypeAndSourceId(c.getCompanyId(), ORIGEN, c.getId()))) {
            if (!"void".equals(e.getStatus())) posting.reverse(e.getId(), "Gasto borrado del proyecto");
        }
        if (c.getBankMovementId() == null) return;
        BankMovement m = movements.findById(c.getBankMovementId()).orElse(null);
        if (m == null) return;
        banks.addMovement(m.getBankAccount().getId(), new BankDtos.MovementRequest(m.getAmount().negate(), BankMovement.DEPOSITO,
                "Gasto borrado · " + m.getDescription(), m.getReference(), LocalDate.now()));
    }
}
