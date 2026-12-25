package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.domain.JournalTemplateLine;
import com.erp_maya.accounting.domain.PostingRule;
import com.erp_maya.accounting.dto.InventoryCheckDtos;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.repository.PostingRuleRepository;
import com.erp_maya.common.TenantContext;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Compara el inventario de la contabilidad con el de la bodega y, si no
 * coinciden, registra la partida que los iguala.
 *
 * Desde la migración 125 los dos se mueven igual, pero lo anterior no se
 * contabilizó: la diferencia con la que arrancaron no se va sola.
 */
@Singleton
public class InventoryCheckService {

    /** Origen de la partida del cuadre. */
    public static final String SOURCE = "inventory_check";

    /**
     * Todo en una sola consulta a propósito: una venta que se registre a la mitad
     * se vería en un inventario y no en el otro, y parecería una diferencia.
     *
     * El libro suma todas las partidas, igual que los reportes: una anulada se
     * compensa con su reversión. Lo que va en camino entre sucursales se valúa al
     * costo con que salió, que es con el que va a entrar.
     */
    private static final String COMPARE = """
            SELECT
              (SELECT COALESCE(SUM(l.debit - l.credit), 0) FROM journal_entry_lines l
               WHERE l.company_id = :companyId AND l.account_id IN (:accounts)),
              (SELECT COALESCE(SUM(s.quantity * COALESCE(NULLIF(p.avg_cost, 0), p.cost, 0)), 0)
               FROM product_stock s JOIN products p ON p.id = s.product_id
               WHERE s.company_id = :companyId AND COALESCE(p.tracks_stock, TRUE)),
              (SELECT COALESCE(SUM(i.quantity * COALESCE(
                          (SELECT SUM(m.quantity * m.unit_cost) / NULLIF(SUM(m.quantity), 0) FROM stock_movements m
                           WHERE m.company_id = t.company_id AND m.product_id = i.product_id
                             AND m.ref_type = 'transfer' AND m.ref_id = t.doc_number
                             AND m.quantity < 0 AND m.unit_cost IS NOT NULL),
                          NULLIF(p.avg_cost, 0), p.cost, 0)), 0)
               FROM transfers t JOIN transfer_items i ON i.transfer_id = t.id JOIN products p ON p.id = i.product_id
               WHERE t.company_id = :companyId AND t.status = 'in_transit' AND COALESCE(p.tracks_stock, TRUE)),
              (SELECT COUNT(DISTINCT p.id) FROM product_stock s JOIN products p ON p.id = s.product_id
               WHERE s.company_id = :companyId AND COALESCE(p.tracks_stock, TRUE) AND s.quantity <> 0
                 AND COALESCE(NULLIF(p.avg_cost, 0), p.cost, 0) = 0)
            """;

    private final PostingService posting;
    private final PostingRuleRepository rules;
    private final AccountRepository accounts;
    private final JournalEntryRepository entries;
    private final EntityManager em;
    private final TenantContext tenant;

    public InventoryCheckService(PostingService posting, PostingRuleRepository rules, AccountRepository accounts,
                                 JournalEntryRepository entries, EntityManager em, TenantContext tenant) {
        this.posting = posting;
        this.rules = rules;
        this.accounts = accounts;
        this.entries = entries;
        this.em = em;
        this.tenant = tenant;
    }

    /**
     * Cómo están los dos inventarios y la partida que los igualaría. No cambia nada.
     *
     * @param counterpartId la contrapartida; nula para la que propone la plantilla
     */
    @Transactional
    public InventoryCheckDtos.Check check(@Nullable Long counterpartId) {
        Long companyId = tenant.getCompanyId();
        List<Account> inventory = InventoryAccounts.of(rules.findByCompanyId(companyId).stream()
                .map(PostingRule::getTemplate).toList());
        List<Long> ids = inventory.stream().map(Account::getId).toList();

        Object[] r = (Object[]) em.createNativeQuery(COMPARE)
                .setParameter("companyId", companyId)
                .setParameter("accounts", ids.isEmpty() ? List.of(-1L) : ids)
                .getSingleResult();
        BigDecimal ledger = money(r[0]);
        BigDecimal warehouse = money(r[1]);
        BigDecimal inTransit = money(r[2]);
        BigDecimal difference = warehouse.add(inTransit).subtract(ledger);

        Plan plan = plan(inventory, ids, difference, counterpartId);
        return new InventoryCheckDtos.Check(ledger, warehouse, inTransit, difference, ((Number) r[3]).longValue(),
                inventory.stream().map(a -> new InventoryCheckDtos.AccountRef(a.getId(), a.getCode(), a.getName())).toList(),
                plan.choosable(), plan.counterpartId(), plan.lines(), plan.problem(), last(companyId, ids));
    }

    /** Registra la partida del cuadre con fecha de hoy. */
    @Transactional
    public InventoryCheckDtos.Last post(InventoryCheckDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        // Con dos personas registrándolo a la vez, la segunda ya ve la partida de la primera.
        rules.lockForCase(companyId, PostingCase.INVENTARIO_CUADRE.code());
        InventoryCheckDtos.Check c = check(req.counterpartId());
        if (c.difference().signum() == 0) {
            throw new IllegalStateException("El inventario de la contabilidad ya coincide con el de la bodega.");
        }
        if (c.difference().compareTo(req.difference()) != 0) {
            throw new IllegalStateException("La diferencia cambió mientras la revisabas: ahora es de "
                    + quetzales(c.difference().abs()) + ". Revísala y vuelve a registrar.");
        }
        if (c.problem() != null) throw new IllegalStateException(c.problem());

        JournalEntry e = posting.postCase(PostingCase.INVENTARIO_CUADRE, SOURCE, null, LocalDate.now(PeriodGuard.GUATEMALA),
                "Cuadre de inventario: bodega " + quetzales(c.warehouse().add(c.inTransit()))
                        + ", contabilidad " + quetzales(c.ledger()),
                null, null, Map.of("diferencia", c.difference()), c.counterpartId(), null);
        return new InventoryCheckDtos.Last(e.getId(), e.getEntryDate(), c.difference());
    }

    // ── La partida ───────────────────────────────────────────────────────

    private record Plan(boolean choosable, Long counterpartId, List<InventoryCheckDtos.Line> lines, String problem) {
        static Plan problem(boolean choosable, Long counterpartId, String problem) {
            return new Plan(choosable, counterpartId, List.of(), problem);
        }
    }

    private Plan plan(List<Account> inventory, List<Long> inventoryIds, BigDecimal difference, Long requested) {
        JournalTemplate tpl = posting.templateFor(PostingCase.INVENTARIO_CUADRE).orElse(null);
        if (tpl == null) return Plan.problem(false, null, PostingService.missingTemplate(PostingCase.INVENTARIO_CUADRE));
        JournalTemplateLine open = tpl.getLines().stream()
                .filter(l -> Boolean.TRUE.equals(l.getUsesDocumentAccount())).findFirst().orElse(null);
        boolean choosable = open != null;
        Long counterpart = !choosable ? null : requested != null ? requested
                : open.getAccount() == null ? null : open.getAccount().getId();
        if (difference.signum() == 0) return new Plan(choosable, counterpart, List.of(), null);
        if (choosable && counterpart == null) {
            return Plan.problem(true, null, "Elige la cuenta contra la que se registra la diferencia.");
        }
        if (inventoryIds.contains(counterpart)) {
            return Plan.problem(true, counterpart, "La contrapartida no puede ser la misma cuenta de inventario.");
        }

        List<PostingService.Line> lines = TemplateEvaluator.evaluate(PostingService.specsOf(tpl),
                new TemplateEvaluator.Context(Map.of("diferencia", difference), counterpart, null, "", null, null));
        // Una plantilla cambiada puede cuadrar y aun así no llevar la diferencia al
        // inventario: se registraría una y otra vez sin corregir nada.
        BigDecimal moved = lines.stream().filter(l -> inventoryIds.contains(l.accountId()))
                .map(l -> l.debit().subtract(l.credit())).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (moved.compareTo(difference) != 0 || TemplateEvaluator.difference(lines).signum() != 0) {
            return Plan.problem(choosable, counterpart, "La plantilla «" + tpl.getName() + "» no lleva toda la diferencia a "
                    + "la cuenta de inventario. Revísala en Contabilidad → Partidas automáticas → Plantillas de partidas.");
        }

        List<InventoryCheckDtos.Line> out = new ArrayList<>();
        for (PostingService.Line l : lines) {
            Account a = inventory.stream().filter(x -> x.getId().equals(l.accountId())).findFirst()
                    .or(() -> accounts.findById(l.accountId()).filter(x -> x.getCompanyId().equals(tenant.getCompanyId())))
                    .orElse(null);
            if (a == null) return Plan.problem(choosable, counterpart, "La cuenta elegida no existe.");
            out.add(new InventoryCheckDtos.Line(a.getCode(), a.getName(), l.debit(), l.credit()));
        }
        return new Plan(choosable, counterpart, out, null);
    }

    /** El último cuadre, con lo que le sumó o le restó al inventario. */
    private InventoryCheckDtos.Last last(Long companyId, List<Long> inventoryIds) {
        return entries.findFirstByCompanyIdAndSourceTypeAndReversesEntryIdIsNullOrderByIdDesc(companyId, SOURCE)
                .map(e -> new InventoryCheckDtos.Last(e.getId(), e.getEntryDate(), e.getLines().stream()
                        .filter(l -> inventoryIds.contains(l.getAccount().getId()))
                        .map(l -> l.getDebit().subtract(l.getCredit()))
                        .reduce(BigDecimal.ZERO, BigDecimal::add)))
                .orElse(null);
    }

    private static String quetzales(BigDecimal v) {
        return String.format(Locale.US, "Q %,.2f", v);
    }

    private static BigDecimal money(Object v) {
        return new BigDecimal(v.toString()).setScale(2, RoundingMode.HALF_UP);
    }
}
