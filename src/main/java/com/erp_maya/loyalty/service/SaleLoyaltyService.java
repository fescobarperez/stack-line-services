package com.erp_maya.loyalty.service;

import com.erp_maya.loyalty.domain.LoyaltyAccount;
import com.erp_maya.loyalty.domain.LoyaltyMovement;
import com.erp_maya.loyalty.dto.LoyaltyDtos.Program;
import com.erp_maya.loyalty.repository.LoyaltyAccountRepository;
import com.erp_maya.loyalty.repository.LoyaltyMovementRepository;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.repository.SaleRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

/**
 * Los puntos en la venta: canjearlos al cobrar, sumarlos al registrarla y
 * deshacerlos si se anula o se le hace una nota de crédito.
 *
 * Solo participan los clientes inscritos (Fidelización → Nuevo miembro) y las
 * empresas con el módulo comercial. Siempre corre dentro de la transacción de
 * quien lo llama y con la cuenta bloqueada: dos cajas no pueden canjear los
 * mismos puntos a la vez.
 */
@Singleton
public class SaleLoyaltyService {

    static final String MODULO = "commercial";
    /** Una nota de débito cobra algo de otra factura: no es una compra. */
    private static final Set<String> NO_SUMAN = Set.of("NCRE", "NDEB", "NABN");

    private final LoyaltyAccountRepository accounts;
    private final LoyaltyMovementRepository movements;
    private final LoyaltyProgramService programs;
    private final SubscriptionService subscriptions;
    private final SaleRepository sales;

    public SaleLoyaltyService(LoyaltyAccountRepository accounts, LoyaltyMovementRepository movements,
                              LoyaltyProgramService programs, SubscriptionService subscriptions, SaleRepository sales) {
        this.accounts = accounts;
        this.movements = movements;
        this.programs = programs;
        this.subscriptions = subscriptions;
        this.sales = sales;
    }

    /**
     * Aparta los puntos que el cliente canjea y devuelve lo que se rebaja. Lo
     * calcula el servidor: la caja solo dice cuántos puntos.
     *
     * @param total lo que se cobraría sin el canje
     */
    public BigDecimal canjear(Sale venta, @Nullable Integer puntos, BigDecimal total) {
        if (puntos == null || puntos == 0) return BigDecimal.ZERO;
        if (puntos < 0) throw new IllegalStateException("Los puntos a canjear no pueden ser negativos.");
        if (!activo(venta.getCompanyId())) {
            throw new IllegalStateException("El plan de la empresa no incluye el programa de puntos.");
        }
        LoyaltyAccount cuenta = cuentaDe(venta.getCompanyId(), venta.getClient());
        if (cuenta == null) throw new IllegalStateException("El cliente no está inscrito en el programa de puntos.");
        if (cuenta.getPointsBalance() < puntos) {
            throw new IllegalStateException(venta.getClient().getName() + " tiene " + cuenta.getPointsBalance()
                    + " puntos: no alcanzan para canjear " + puntos + ".");
        }
        BigDecimal valor = LoyaltyRules.valor(programs.load(venta.getCompanyId()), puntos);
        if (valor.signum() <= 0) throw new IllegalStateException("Esos puntos no alcanzan para rebajar nada.");
        if (valor.compareTo(total) > 0) {
            throw new IllegalStateException("Los " + puntos + " puntos valen Q " + valor.toPlainString()
                    + " y la venta es de Q " + total.setScale(2, RoundingMode.HALF_UP).toPlainString() + ": canjea menos.");
        }
        venta.setLoyaltyAccountId(cuenta.getId());
        venta.setLoyaltyPointsRedeemed(puntos);
        venta.setLoyaltyDiscount(valor);
        return valor;
    }

    /** Descuenta lo canjeado y suma lo que dio la compra. Se llama con la venta ya guardada. */
    public void registrar(Sale venta) {
        if (NO_SUMAN.contains(venta.getDocType()) || venta.getClient() == null || !activo(venta.getCompanyId())) return;
        LoyaltyAccount cuenta = cuentaDe(venta.getCompanyId(), venta.getClient());
        if (cuenta == null) return;
        Program p = programs.load(venta.getCompanyId());
        LocalDate hoy = LocalDate.now();

        int ganados = 0;
        if (!venta.isCredit() || p.earnOnCredit()) {
            boolean primeraDelMes = p.bonuses().firstOfMonth().active()
                    && !sales.comproDesde(cuenta.getId(), venta.getId(), hoy.withDayOfMonth(1));
            BigDecimal multiplicador = LoyaltyRules.nivel(p, cuenta.getPointsEarned()).multiplier()
                    .multiply(LoyaltyRules.bono(p, hoy, venta.getClient().getBirthDate(), primeraDelMes));
            ganados = LoyaltyRules.puntos(p, venta.getTotal(), multiplicador);
        }
        venta.setLoyaltyAccountId(cuenta.getId());
        venta.setLoyaltyPointsEarned(ganados);

        int canjeados = venta.getLoyaltyPointsRedeemed();
        if (canjeados > 0) {
            mover(cuenta, venta, "redeemed", -canjeados, venta.getLoyaltyDiscount());
            cuenta.setPointsRedeemed(cuenta.getPointsRedeemed() + canjeados);
        }
        if (ganados > 0) {
            mover(cuenta, venta, "earned", ganados, venta.getTotal());
            cuenta.setPointsEarned(cuenta.getPointsEarned() + ganados);
        }
        cuenta.setTotalSpent(cuenta.getTotalSpent().add(venta.getTotal()));
        cuenta.setLastPurchaseDate(hoy);
        cuenta.setLastActivityDate(hoy);
        cuenta.setTier(LoyaltyRules.nivel(p, cuenta.getPointsEarned()).code());
    }

    /**
     * Deshace la parte de los puntos que corresponde a lo acreditado y la anota
     * en la propia nota, para poder devolverla si la nota se anula. El saldo
     * puede quedar negativo si el cliente ya gastó los puntos: los debe.
     *
     * @param acreditado suma de las notas vigentes de la venta, incluida esta
     */
    public void acreditar(Sale venta, Sale nota, BigDecimal acreditado) {
        if (venta.getLoyaltyAccountId() == null) return;
        LoyaltyAccount cuenta = cuenta(venta.getCompanyId(), venta.getLoyaltyAccountId());
        if (cuenta == null) return;
        List<Sale> previas = sales.findByCompanyIdAndRelatedSaleIdAndStatusNot(venta.getCompanyId(), venta.getId(), "cancelled")
                .stream().filter(n -> !n.getId().equals(nota.getId())).toList();
        int ganados = LoyaltyRules.porDeshacer(venta.getLoyaltyPointsEarned(), venta.getTotal(), acreditado,
                previas.stream().mapToInt(Sale::getLoyaltyPointsEarned).sum());
        int canjeados = LoyaltyRules.porDeshacer(venta.getLoyaltyPointsRedeemed(), venta.getTotal(), acreditado,
                previas.stream().mapToInt(Sale::getLoyaltyPointsRedeemed).sum());
        nota.setLoyaltyAccountId(cuenta.getId());
        nota.setLoyaltyPointsEarned(ganados);
        nota.setLoyaltyPointsRedeemed(canjeados);
        deshacer(cuenta, nota, ganados, canjeados, nota.getTotal());
    }

    /** Anular una venta deshace sus puntos; anular una nota de crédito los vuelve a poner. */
    public void anular(Sale doc) {
        if (doc.getLoyaltyAccountId() == null) return;
        LoyaltyAccount cuenta = cuenta(doc.getCompanyId(), doc.getLoyaltyAccountId());
        if (cuenta == null) return;
        int signo = NO_SUMAN.contains(doc.getDocType()) ? -1 : 1;
        deshacer(cuenta, doc, signo * doc.getLoyaltyPointsEarned(), signo * doc.getLoyaltyPointsRedeemed(),
                signo > 0 ? doc.getTotal() : doc.getTotal().negate());
        if (signo > 0) cuenta.setLastPurchaseDate(sales.ultimaCompra(cuenta.getId(), doc.getId()).orElse(null));
    }

    private void deshacer(LoyaltyAccount cuenta, Sale doc, int ganados, int canjeados, BigDecimal monto) {
        if (canjeados != ganados) mover(cuenta, doc, "reversed", canjeados - ganados, monto.abs());
        cuenta.setPointsEarned(cuenta.getPointsEarned() - ganados);
        cuenta.setPointsRedeemed(cuenta.getPointsRedeemed() - canjeados);
        cuenta.setTotalSpent(cuenta.getTotalSpent().subtract(monto));
        cuenta.setTier(LoyaltyRules.nivel(programs.load(cuenta.getCompanyId()), cuenta.getPointsEarned()).code());
    }

    private void mover(LoyaltyAccount cuenta, Sale doc, String tipo, int puntos, BigDecimal monto) {
        LoyaltyMovement m = new LoyaltyMovement();
        m.setCompanyId(cuenta.getCompanyId());
        m.setAccount(cuenta);
        m.setMovementType(tipo);
        m.setPoints(puntos);
        m.setSale(doc);
        m.setReference(doc.getDocNumber());
        m.setAmount(monto);
        m.setMovementDate(LocalDate.now());
        movements.save(m);
        cuenta.setPointsBalance(cuenta.getPointsBalance() + puntos);
    }

    private boolean activo(Long companyId) {
        return subscriptions.modules(companyId).contains(MODULO);
    }

    private @Nullable LoyaltyAccount cuentaDe(Long companyId, @Nullable Client c) {
        return c == null ? null : accounts.lockByClient(companyId, c.getId())
                .flatMap(id -> accounts.findByIdAndCompanyId(id, companyId)).orElse(null);
    }

    private @Nullable LoyaltyAccount cuenta(Long companyId, Long id) {
        return accounts.lockFor(companyId, id).flatMap(x -> accounts.findByIdAndCompanyId(x, companyId)).orElse(null);
    }
}
