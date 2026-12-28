package com.erp_maya.salud.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.salud.domain.Charge;
import com.erp_maya.salud.domain.ChargeGroup;
import com.erp_maya.salud.domain.PatientPackage;
import com.erp_maya.salud.domain.SaludCredit;
import com.erp_maya.salud.repository.ChargeGroupRepository;
import com.erp_maya.salud.repository.ChargeRepository;
import com.erp_maya.salud.repository.PatientPackageRepository;
import com.erp_maya.salud.repository.SaludCreditRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Lo que una factura le dio a un paciente sigue la suerte de la factura.
 *
 * Un anticipo, un paquete y una cita cobrada nacen con su factura. Anularla o
 * acreditarla en Facturación solo tocaba lo fiscal y lo contable: el paciente
 * conservaba el saldo o las sesiones de un dinero que ya se le había devuelto.
 *
 * Una factura que no es de la clínica no tiene nada de esto y pasa de largo.
 */
@Singleton
public class SaludInvoiceService {

    /** Con esto empieza el motivo de un cobro que anuló una nota de crédito. */
    private static final String POR_NOTA = "Nota de crédito ";

    private final ChargeRepository charges;
    private final ChargeGroupRepository groups;
    private final PatientPackageRepository packages;
    private final SaludCreditRepository credits;
    private final TenantContext tenant;

    public SaludInvoiceService(ChargeRepository charges, ChargeGroupRepository groups, PatientPackageRepository packages,
                               SaludCreditRepository credits, TenantContext tenant) {
        this.charges = charges;
        this.groups = groups;
        this.packages = packages;
        this.credits = credits;
        this.tenant = tenant;
    }

    /** Se anula la factura: el paciente pierde lo que le dio, si todavía no lo usó. */
    @Transactional
    public void facturaAnulada(Sale venta, String motivo, @Nullable Long userId) {
        for (SaludCredit a : anticiposDe(venta)) quitarSaldo(a, a.getAmount(), venta.getId(), "Factura anulada: " + motivo, userId);
        for (PatientPackage p : packages.findByCompanyIdAndSaleId(tenant.getCompanyId(), venta.getId())) {
            if (CajaRules.PK_ANULADO.equals(p.getStatus())) continue;
            if (p.getSessionsUsed() > 0) {
                throw new IllegalStateException("Del paquete «" + p.getName() + "» de esta factura ya se usaron "
                        + p.getSessionsUsed() + " de " + p.getSessionsTotal() + " sesiones. Anula primero esos cobros en Salud, "
                        + "o devuelve lo que falta con una nota de crédito.");
            }
            p.setStatus(CajaRules.PK_ANULADO);
            packages.update(p);
        }
        anularCobros(venta, "Factura anulada: " + motivo, userId);
    }

    /**
     * Se le hace una nota de crédito a la factura. Del anticipo se quita lo que diga la
     * nota. El paquete y las citas, solo cuando la nota deja la factura en cero: una
     * parcial es una rebaja del precio.
     */
    @Transactional
    public void facturaAcreditada(Sale venta, Sale nota, boolean completa, @Nullable Long userId) {
        String motivo = POR_NOTA + nota.getDocNumber();
        BigDecimal falta = nota.getTotal();
        for (SaludCredit a : anticiposDe(venta)) {
            BigDecimal quita = falta.min(a.getAmount());
            if (quita.signum() > 0) quitarSaldo(a, quita, nota.getId(), motivo, userId);
            falta = falta.subtract(quita);
        }
        if (!completa) return;
        for (PatientPackage p : packages.findByCompanyIdAndSaleId(tenant.getCompanyId(), venta.getId())) {
            p.setStatus(CajaRules.PK_ANULADO);   // las sesiones que ya usó se quedan como están
            packages.update(p);
        }
        anularCobros(venta, motivo, userId);
    }

    /** Se anula una nota de crédito: el paciente recupera lo que la nota le había quitado. */
    @Transactional
    public void notaAnulada(Sale nota, @Nullable Long userId) {
        if (nota.getRelatedSaleId() == null) return;
        Long companyId = tenant.getCompanyId();
        String motivo = POR_NOTA + nota.getDocNumber();
        if (cobrosDe(nota.getRelatedSaleId()).stream().anyMatch(c -> motivo.equals(c.getVoidReason()))) {
            throw new IllegalStateException("La nota " + nota.getDocNumber() + " dejó por cobrar las citas de su factura. "
                    + "No se anula: cóbralas de nuevo en Salud y saldrá otra factura.");
        }
        for (SaludCredit d : List.copyOf(credits.findByCompanyIdAndSaleId(companyId, nota.getId()))) {
            if (!CajaRules.CR_DEVUELTO.equals(d.getKind())) continue;
            mover(d.getPatientId(), CajaRules.CR_ANTICIPO, d.getAmount().negate(), nota.getId(), null, motivo + " anulada", userId);
        }
        for (PatientPackage p : packages.findByCompanyIdAndSaleId(companyId, nota.getRelatedSaleId())) {
            if (!CajaRules.PK_ANULADO.equals(p.getStatus())) continue;
            p.setStatus(p.getSessionsUsed() >= p.getSessionsTotal() ? CajaRules.PK_AGOTADO : CajaRules.PK_ACTIVO);
            packages.update(p);
        }
    }

    /** Anula un cobro: la sesión vuelve al paquete y el anticipo aplicado, al saldo. */
    @Transactional
    public void anularCobro(Charge c, String motivo, @Nullable Long userId) {
        c.setStatus(CajaRules.ANULADO);
        c.setVoidedAt(Instant.now());
        c.setVoidedBy(userId);
        c.setVoidReason(corto(motivo));
        charges.update(c);
        if (c.getPatientPackageId() != null) {
            packages.findById(c.getPatientPackageId()).ifPresent(p -> {
                CajaRules.devolver(p);
                packages.update(p);
            });
        }
        if (c.getCreditAmount().signum() > 0) {
            mover(c.getPatientId(), CajaRules.CR_REVERSO, c.getCreditAmount(), null, c.getId(), "Cobro anulado: " + motivo, userId);
        }
    }

    @Transactional
    public void anularGrupo(ChargeGroup g, String motivo, @Nullable Long userId) {
        g.setStatus(CajaRules.ANULADO);
        g.setVoidedAt(Instant.now());
        g.setVoidedBy(userId);
        g.setVoidReason(corto(motivo));
        groups.update(g);
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private void anularCobros(Sale venta, String motivo, @Nullable Long userId) {
        for (Charge c : cobrosDe(venta.getId())) {
            if (CajaRules.VIGENTE.equals(c.getStatus())) anularCobro(c, motivo, userId);
        }
        for (ChargeGroup g : groups.findByCompanyIdAndSaleId(tenant.getCompanyId(), venta.getId())) {
            if (CajaRules.VIGENTE.equals(g.getStatus())) anularGrupo(g, motivo, userId);
        }
    }

    /** Las citas que cobró una factura: la suya, o las de su grupo en la Caja de la clínica. */
    private List<Charge> cobrosDe(Long saleId) {
        Long companyId = tenant.getCompanyId();
        List<Charge> todos = new ArrayList<>(charges.findByCompanyIdAndSaleId(companyId, saleId));
        for (ChargeGroup g : groups.findByCompanyIdAndSaleId(companyId, saleId)) {
            charges.findByGroupId(g.getId()).stream()
                    .filter(c -> todos.stream().noneMatch(t -> t.getId().equals(c.getId()))).forEach(todos::add);
        }
        return todos;
    }

    private List<SaludCredit> anticiposDe(Sale venta) {
        return credits.findByCompanyIdAndSaleId(tenant.getCompanyId(), venta.getId()).stream()
                .filter(c -> CajaRules.CR_ANTICIPO.equals(c.getKind())).toList();
    }

    /** Le quita al paciente un anticipo que se le devuelve, si todavía lo tiene. */
    private void quitarSaldo(SaludCredit anticipo, BigDecimal monto, Long saleId, String notas, @Nullable Long userId) {
        Long companyId = tenant.getCompanyId();
        credits.bloquear(companyId, List.of(anticipo.getPatientId()));
        BigDecimal queda = credits.balance(anticipo.getPatientId(), companyId);
        if (queda.compareTo(monto) < 0) {
            throw new IllegalStateException("Ese anticipo ya se usó: al paciente le quedan Q "
                    + CajaRules.q(queda).toPlainString() + " a favor y se le devolverían Q " + CajaRules.q(monto).toPlainString()
                    + ". Anula primero los cobros donde se aplicó, o devuelve solo lo que queda con una nota de crédito.");
        }
        mover(anticipo.getPatientId(), CajaRules.CR_DEVUELTO, monto.negate(), saleId, null, notas, userId);
    }

    private void mover(Long patientId, String kind, BigDecimal monto, @Nullable Long saleId, @Nullable Long chargeId,
                       String notas, @Nullable Long userId) {
        SaludCredit m = new SaludCredit();
        m.setCompanyId(tenant.getCompanyId());
        m.setPatientId(patientId);
        m.setKind(kind);
        m.setAmount(CajaRules.q(monto));
        m.setSaleId(saleId);
        m.setChargeId(chargeId);
        m.setNotes(corto(notas));
        m.setCreatedBy(userId);
        m.setCreatedAt(Instant.now());
        credits.save(m);
    }

    private static String corto(String s) {
        return s.length() > 300 ? s.substring(0, 300) : s;
    }
}
