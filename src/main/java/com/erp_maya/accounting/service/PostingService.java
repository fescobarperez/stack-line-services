package com.erp_maya.accounting.service;

import com.erp_maya.accounting.domain.Account;
import com.erp_maya.accounting.domain.AccountingPeriod;
import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.domain.JournalEntryLine;
import com.erp_maya.accounting.domain.JournalTemplate;
import com.erp_maya.accounting.domain.JournalTemplateLine;
import com.erp_maya.accounting.domain.PostingRule;
import com.erp_maya.accounting.dto.AccountAggregate;
import com.erp_maya.accounting.repository.AccountRepository;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.repository.PostingRuleRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * El único lugar por donde nace una partida contable.
 *
 * Antes cada módulo que quisiera contabilizar tenía que armar la partida a
 * mano —resolver cuentas, cuadrar débitos con créditos, encontrar el período—
 * y solo Activos Fijos lo hacía. Con cinco módulos haciéndolo cada uno a su
 * manera, la primera partida descuadrada era cuestión de tiempo.
 *
 * Aquí se centraliza lo que no puede salir mal: que sume igual de los dos
 * lados, que caiga en un período abierto, y que un mismo documento no se
 * contabilice dos veces.
 */
@Singleton
public class PostingService {

    private final JournalEntryRepository entries;
    private final AccountRepository accounts;
    private final PeriodGuard periods;
    private final CompanySettingRepository settings;
    private final PostingRuleRepository rules;
    private final TenantContext tenant;

    public PostingService(JournalEntryRepository entries, AccountRepository accounts,
                          PeriodGuard periods, CompanySettingRepository settings,
                          PostingRuleRepository rules, TenantContext tenant) {
        this.entries = entries;
        this.accounts = accounts;
        this.periods = periods;
        this.settings = settings;
        this.rules = rules;
        this.tenant = tenant;
    }

    /**
     * Un renglón por escribir. Normalmente la cuenta se resuelve por
     * `accountKey` (la clave del mapeo). Si `accountId` viene informado, esa
     * cuenta gana: es la que el usuario eligió en el propio documento —p.ej. la
     * caja concreta de un cobro en efectivo— y no la cuenta por defecto del rol.
     */
    public record Line(String accountKey, Long accountId, BigDecimal debit, BigDecimal credit,
                       String description, Long costCenterId) {

        public static Line debit(String key, BigDecimal amount, String desc, Long cc) {
            return new Line(key, null, amount, BigDecimal.ZERO, desc, cc);
        }

        public static Line credit(String key, BigDecimal amount, String desc, Long cc) {
            return new Line(key, null, BigDecimal.ZERO, amount, desc, cc);
        }

        /** Débito contra una cuenta explícita; `key` queda como respaldo si el id no resuelve. */
        public static Line debitAccount(String key, Long accountId, BigDecimal amount, String desc, Long cc) {
            return new Line(key, accountId, amount, BigDecimal.ZERO, desc, cc);
        }
    }

    /**
     * Registra una partida. Devuelve null si no había nada que registrar —una
     * venta de cero, por ejemplo— en vez de dejar una partida vacía en el libro.
     *
     * @param sourceType qué originó la partida: "sale", "payment", "purchase"…
     * @param sourceId   id del documento. Junto con sourceType impide el doble asiento.
     */
    @Transactional
    public JournalEntry post(String sourceType, Long sourceId, LocalDate date,
                             String description, String reference, List<Line> lines) {
        return write(sourceType, sourceId, date, description, reference, lines, null, null);
    }

    /**
     * Registra la partida de un caso de uso con la plantilla que la empresa le
     * asoció (Contabilidad → Partidas automáticas). Los módulos solo entregan sus
     * montos; qué cuentas se mueven lo decide la plantilla.
     *
     * Sin plantilla asociada y activa, la operación se bloquea: una venta sin
     * partida descuadra el libro en silencio, y eso es peor que detener la caja
     * con un mensaje que dice qué configurar.
     *
     * @param documentAccountId la cuenta que el usuario eligió en el documento
     *                          (caja o banco de un cobro); null si no aplica
     * @param tercero           cliente o proveedor, para el texto de las líneas
     */
    @Transactional
    public JournalEntry postCase(PostingCase useCase, String sourceType, Long sourceId, LocalDate date,
                                 String description, String reference, String tercero,
                                 Map<String, BigDecimal> amounts, Long documentAccountId, Long costCenterId) {
        JournalTemplate tpl = templateFor(useCase).orElseThrow(() -> new IllegalStateException(missingTemplate(useCase)));
        List<Line> lines = evaluar(tpl, useCase, new TemplateEvaluator.Context(amounts, documentAccountId, costCenterId,
                description, reference, tercero));
        return write(sourceType, sourceId, date, description, reference, lines, tpl.getId(), tpl.getVersion());
    }

    /** Las líneas que escribiría {@link #postCase}, sin escribir nada: para enseñarlas antes de registrarlas. */
    @Transactional
    public List<Line> previewCase(PostingCase useCase, String description, String reference, Map<String, BigDecimal> amounts) {
        JournalTemplate tpl = templateFor(useCase).orElseThrow(() -> new IllegalStateException(missingTemplate(useCase)));
        return evaluar(tpl, useCase, new TemplateEvaluator.Context(amounts, null, null, description, reference, null))
                .stream().filter(l -> sig(l.debit()) || sig(l.credit())).toList();
    }

    private static List<Line> evaluar(JournalTemplate tpl, PostingCase useCase, TemplateEvaluator.Context ctx) {
        List<Line> lines = TemplateEvaluator.evaluate(specsOf(tpl), ctx);

        // Una plantilla que cuadra con el ejemplo puede no cuadrar con una
        // operación real si alguien la cambió mal: se dice cuál y dónde.
        BigDecimal diferencia = TemplateEvaluator.difference(lines);
        if (diferencia.signum() != 0) {
            throw new IllegalStateException(String.format(
                    "La plantilla «%s» no cuadra para %s %s: diferencia %s. "
                    + "Revísala en Contabilidad → Partidas automáticas → Plantillas de partidas.",
                    tpl.getName(), useCase.label(), ctx.ref() == null ? "" : ctx.ref(),
                    round(diferencia).toPlainString()));
        }
        return lines;
    }

    /** La plantilla que la empresa le asoció a un caso de uso, si hay una activa. */
    @Transactional
    public Optional<JournalTemplate> templateFor(PostingCase useCase) {
        return rules.findByCompanyIdAndUseCase(tenant.getCompanyId(), useCase.code())
                .filter(r -> Boolean.TRUE.equals(r.getActive()))
                .map(PostingRule::getTemplate)
                .filter(t -> Boolean.TRUE.equals(t.getActive()) && useCase.code().equals(t.getUseCase()));
    }

    /** ¿Se podría registrar una partida de ese caso con esa fecha? Si no, falla diciendo qué falta: la plantilla o abrir el período. */
    @Transactional
    public void checkReady(PostingCase useCase, LocalDate date) {
        if (templateFor(useCase).isEmpty()) throw new IllegalStateException(missingTemplate(useCase));
        periods.openFor(date, tenant.getCompanyId());
    }

    /**
     * La fecha con que se asienta un documento ajeno, como la factura de un
     * proveedor: la suya, o la de hoy si es futura o si su mes ya se cerró. Una
     * factura que llega tarde se registra en el mes abierto, no se rechaza.
     */
    @Transactional
    public LocalDate dateFor(LocalDate documentDate) {
        LocalDate hoy = LocalDate.now(PeriodGuard.GUATEMALA);
        return documentDate != null && !documentDate.isAfter(hoy)
                && periods.admits(documentDate, tenant.getCompanyId()) ? documentDate : hoy;
    }

    /** Las líneas de una plantilla, en el formato que evalúa {@link TemplateEvaluator}. */
    public static List<TemplateEvaluator.LineSpec> specsOf(JournalTemplate tpl) {
        List<TemplateEvaluator.LineSpec> out = new ArrayList<>();
        for (JournalTemplateLine l : tpl.getLines()) {
            out.add(new TemplateEvaluator.LineSpec(l.getSide(),
                    l.getAccount() != null ? l.getAccount().getId() : null,
                    Boolean.TRUE.equals(l.getUsesDocumentAccount()),
                    l.amountKeys(), l.getDescription(),
                    !Boolean.FALSE.equals(l.getUseCostCenter())));
        }
        return out;
    }

    /**
     * La cuenta configurada en una clave posting.* de la empresa, si existe.
     * Respaldo para documentos que no traen su cuenta (un banco sin cuenta
     * contable asignada).
     */
    public Optional<Long> accountIdForKey(String key) {
        return settings.findByCompanyIdAndSettingKey(tenant.getCompanyId(), key)
                .map(CompanySetting::getSettingValue)
                .map(Long::valueOf);
    }

    /** Qué decir cuando un caso no tiene plantilla: cuál es y dónde se le asocia una. */
    static String missingTemplate(PostingCase useCase) {
        return "No hay plantilla de partida asociada a «" + useCase.label()
                + "». Asóciala en Contabilidad → Partidas automáticas → Asociación con casos de uso.";
    }

    private JournalEntry write(String sourceType, Long sourceId, LocalDate date, String description,
                               String reference, List<Line> lines, Long templateId, Integer templateVersion) {
        Long companyId = tenant.getCompanyId();

        // Las líneas en cero no se escriben: una venta exenta no debe dejar un
        // renglón de IVA en cero ensuciando la partida.
        List<Line> real = lines.stream()
                .filter(l -> l != null && (sig(l.debit()) || sig(l.credit())))
                .toList();
        if (real.isEmpty()) return null;

        JournalEntry entry = new JournalEntry();
        entry.setCompanyId(companyId);
        entry.setEntryDate(date != null ? date : LocalDate.now());
        entry.setEntryType("auto");
        entry.setDescription(description);
        entry.setReference(reference);
        entry.setSourceType(sourceType);
        entry.setSourceId(sourceId);
        entry.setTemplateId(templateId);
        entry.setTemplateVersion(templateVersion);
        entry.setPeriod(periods.openFor(entry.getEntryDate(), companyId));
        for (Line l : real) {
            Account acc = l.accountId() != null
                    ? accountById(l.accountId(), companyId)
                    : account(l.accountKey(), companyId);
            addLine(entry, acc, l.debit(), l.credit(), l.description(), l.costCenterId());
        }
        return save(entry);
    }

    private static void addLine(JournalEntry entry, Account account, BigDecimal debit, BigDecimal credit,
                                String description, Long costCenterId) {
        JournalEntryLine jl = new JournalEntryLine();
        jl.setCompanyId(entry.getCompanyId());
        jl.setAccount(account);
        jl.setDebit(round(debit));
        jl.setCredit(round(credit));
        jl.setDescription(description);
        jl.setCostCenterId(costCenterId);
        entry.addLine(jl);
    }

    private JournalEntry save(JournalEntry entry) {
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        for (JournalEntryLine l : entry.getLines()) {
            debit = debit.add(l.getDebit());
            credit = credit.add(l.getCredit());
        }

        // La partida descuadrada es el error que corrompe la contabilidad en
        // silencio: se detecta aquí y se cae, en vez de guardarla.
        if (debit.compareTo(credit) != 0) {
            throw new IllegalStateException(String.format(
                    "Partida descuadrada en %s: débitos %s contra créditos %s. Diferencia %s.",
                    entry.getSourceType(), debit, credit, debit.subtract(credit)));
        }

        entry.setTotalDebit(debit);
        entry.setTotalCredit(credit);
        entry.setStatus("posted");
        return entries.save(entry);
    }

    // ── Cierre del ejercicio ─────────────────────────────────────────────

    /** El tipo de la partida que cierra el año. Los reportes de resultados no la cuentan. */
    public static final String CLOSING = "closing";
    private static final String CLOSING_SOURCE = "fiscal_close";

    /**
     * La partida de cierre: deja en cero cada cuenta de resultados y lleva la
     * diferencia a la cuenta de capital elegida. Devuelve null si el año no tuvo
     * movimiento.
     *
     * Una cuenta de resultados suspendida también se cierra: lo que ya no admite
     * son movimientos nuevos, y aquí solo se liquida el saldo que tenía.
     *
     * @param balances los saldos por liquidar, solo de cuentas de resultados
     */
    @Transactional
    public JournalEntry postClosing(AccountingPeriod period, List<AccountAggregate> balances, Long resultAccountId) {
        Long companyId = tenant.getCompanyId();
        int year = period.getEndDate().getYear();
        JournalEntry entry = new JournalEntry();
        entry.setCompanyId(companyId);
        entry.setEntryDate(period.getEndDate());
        entry.setEntryType(CLOSING);
        entry.setDescription("Cierre del ejercicio " + year);
        entry.setReference("CIERRE-" + year);
        entry.setSourceType(CLOSING_SOURCE);
        entry.setSourceId(period.getId());
        entry.setPeriod(periods.openFor(period.getEndDate(), companyId));

        BigDecimal result = BigDecimal.ZERO;   // crédito menos débito: positivo si se ganó
        for (AccountAggregate a : balances) {
            BigDecimal net = round(a.credit()).subtract(round(a.debit()));
            if (net.signum() == 0) continue;
            result = result.add(net);
            Account account = accounts.findById(a.accountId()).orElseThrow();
            addLine(entry, account, net.max(BigDecimal.ZERO), net.negate().max(BigDecimal.ZERO),
                    "Cierre de " + a.name(), null);
        }
        if (entry.getLines().isEmpty()) return null;
        if (result.signum() != 0) {
            addLine(entry, accountById(resultAccountId, companyId),
                    result.negate().max(BigDecimal.ZERO), result.max(BigDecimal.ZERO),
                    "Resultado del ejercicio " + year, null);
        }
        return save(entry);
    }

    /** Deshace la partida de cierre de un período que se reabre, con su misma fecha. */
    @Transactional
    public void reverseClosing(AccountingPeriod period, String reason) {
        entries.findByCompanyIdAndSourceTypeAndSourceId(tenant.getCompanyId(), CLOSING_SOURCE, period.getId()).stream()
                .filter(e -> !"void".equals(e.getStatus()))
                .forEach(e -> reverse(e, e.getEntryDate(), CLOSING, reason));
    }

    /**
     * Reversa una partida con su espejo. No se borra ni se edita: una partida
     * emitida es un hecho, y corregirla borrándola deja el libro sin rastro de
     * que existió.
     */
    @Transactional
    public JournalEntry reverse(Long entryId, String reason) {
        Long companyId = tenant.getCompanyId();
        JournalEntry orig = entries.findById(entryId)
                .filter(e -> e.getCompanyId().equals(companyId))
                .orElseThrow(() -> new IllegalStateException("Partida " + entryId + " no encontrada"));
        if ("void".equals(orig.getStatus())) {
            throw new IllegalStateException("La partida " + entryId + " ya fue reversada");
        }

        return reverse(orig, LocalDate.now(), orig.getEntryType(), reason);
    }

    private JournalEntry reverse(JournalEntry orig, LocalDate date, String type, String reason) {
        JournalEntry rev = new JournalEntry();
        rev.setCompanyId(orig.getCompanyId());
        rev.setEntryDate(date);
        rev.setEntryType(type);
        rev.setDescription("Reversión de " + orig.getDescription()
                + (reason != null && !reason.isBlank() ? " · " + reason : ""));
        rev.setReference(orig.getReference());
        rev.setSourceType(orig.getSourceType());
        rev.setReversesEntryId(orig.getId());
        rev.setPeriod(periods.openFor(date, orig.getCompanyId()));

        // sourceId queda nulo a propósito: el índice único que impide el doble
        // asiento no debe contar la reversión como un segundo registro.
        for (JournalEntryLine l : orig.getLines()) {   // espejo
            addLine(rev, l.getAccount(), l.getCredit(), l.getDebit(), l.getDescription(), l.getCostCenterId());
        }

        orig.setStatus("void");
        entries.update(orig);
        return save(rev);
    }

    // ── Interno ──────────────────────────────────────────────────────────

    /**
     * La cuenta configurada para una clave del mapeo.
     *
     * El mensaje nombra la clave que falta porque el error llega en medio de
     * una venta: quien lo lea necesita saber qué configurar, no que "faltó una
     * cuenta".
     */
    private Account account(String key, Long companyId) {
        String id = settings.findByCompanyIdAndSettingKey(companyId, key)
                .map(CompanySetting::getSettingValue)
                .orElseThrow(() -> new IllegalStateException(
                        "No hay cuenta contable configurada para '" + key
                        + "'. Revisa Contabilidad → Partidas automáticas."));
        return accounts.findById(Long.valueOf(id))
                .filter(a -> a.getCompanyId().equals(companyId))
                .map(AccountStatusRules::exigirHabilitada)
                .orElseThrow(() -> new IllegalStateException(
                        "La cuenta configurada en '" + key + "' (id " + id + ") ya no existe."));
    }

    /**
     * La cuenta que el usuario eligió explícitamente en el documento. Se exige
     * que sea de detalle (allows_entries): postear contra una cuenta de
     * agrupación deja el mayor sin el desglose que la cuenta padre resume.
     * Y que no esté suspendida.
     */
    private Account accountById(Long accountId, Long companyId) {
        Account acc = accounts.findById(accountId)
                .filter(a -> a.getCompanyId().equals(companyId))
                .orElseThrow(() -> new IllegalStateException(
                        "La cuenta seleccionada (id " + accountId + ") no existe."));
        if (Boolean.FALSE.equals(acc.getAllowsEntries())) {
            throw new IllegalStateException(
                    "La cuenta " + acc.getCode() + " no admite partidas directas; elige una cuenta de detalle.");
        }
        return AccountStatusRules.exigirHabilitada(acc);
    }

    private static boolean sig(BigDecimal v) {
        return v != null && v.signum() != 0;
    }

    private static BigDecimal round(BigDecimal v) {
        return (v != null ? v : BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
    }

    /** Azúcar para armar la lista sin repetir `new ArrayList<>()` en cada llamador. */
    public static List<Line> lines(Line... ls) {
        List<Line> out = new ArrayList<>();
        for (Line l : ls) if (l != null) out.add(l);
        return out;
    }
}
