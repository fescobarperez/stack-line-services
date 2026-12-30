package com.erp_maya.partner.service;

import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.common.TenantContext;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.domain.ClientBalance;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;

/**
 * Si se le puede vender a un cliente. Antes el estado «Bloqueado» y el límite
 * de crédito solo se mostraban en la ficha: ninguna venta los miraba.
 *
 *   - Bloqueado: no se le vende. La empresa puede dejar que compre de contado
 *     (`clients.blocked_scope` = credit, en Configuración → Clientes).
 *   - Límite: una venta al crédito que lo pase pide autorización de un
 *     superior, con los umbrales de Autorizaciones (tipo `credit_limit`). Cada
 *     autorización vale para ese cliente y para una sola venta.
 *     Límite en cero es «sin límite definido» y no frena; la caja puede exigir que
 *     lo tenga (`pos.credit_requires_limit`, en PosCreditService).
 */
@Singleton
public class ClientCreditPolicy {

    public static final String BLOQUEADO = "blocked";
    /** `all` (por defecto): no se le vende nada. `credit`: solo de contado. */
    public static final String SETTING_BLOCKED = "clients.blocked_scope";
    public static final String AUTORIZACION = "credit_limit";
    private static final String SOLO_CREDITO = "credit";
    private static final BigDecimal CIEN = BigDecimal.valueOf(100);

    private final ClientBalanceRepository balances;
    private final CompanySettingRepository settings;
    private final AuthorizationGate gate;
    private final TenantContext tenant;

    public ClientCreditPolicy(ClientBalanceRepository balances, CompanySettingRepository settings,
                              AuthorizationGate gate, TenantContext tenant) {
        this.balances = balances;
        this.settings = settings;
        this.gate = gate;
        this.tenant = tenant;
    }

    /**
     * Se llama antes de registrar la venta: el saldo todavía no la incluye.
     *
     * @param documento el número de la venta: ahí queda usada la autorización
     * @return la autorización que usa la venta; null si no le hizo falta.
     */
    public @Nullable Long revisar(@Nullable Client c, boolean credito, BigDecimal total,
                                  @Nullable Long autorizacionId, String documento) {
        if (c == null) return null;
        if (BLOQUEADO.equals(c.getStatus())) {
            if (credito) {
                throw new IllegalStateException(c.getName() + " está bloqueado: no se le puede vender al crédito.");
            }
            if (!soloCredito()) {
                throw new IllegalStateException(c.getName() + " está bloqueado: no se le puede vender. "
                        + "Se desbloquea en su ficha de Clientes.");
            }
        }
        return credito ? revisarLimite(c, total, autorizacionId, documento) : null;
    }

    private boolean soloCredito() {
        return settings.findByCompanyIdAndSettingKey(tenant.getCompanyId(), SETTING_BLOCKED)
                .map(s -> SOLO_CREDITO.equals(s.getSettingValue())).orElse(false);
    }

    private @Nullable Long revisarLimite(Client c, BigDecimal total, @Nullable Long autorizacionId, String documento) {
        BigDecimal saldo = balances.findById(c.getId()).map(ClientBalance::getBalance).orElse(BigDecimal.ZERO);
        BigDecimal uso = porcentaje(saldo, total, c.getCreditLimit());
        if (uso == null) return null;
        return gate.exigir(
                new AuthorizationGate.Operacion(AUTORIZACION, total, null, uso, null, "clienteId", c.getId(), documento),
                autorizacionId,
                nivel -> c.getName() + " quedaría debiendo " + q(saldo.add(total))
                        + " y su límite de crédito es " + q(c.getCreditLimit())
                        + ". Requiere autorización de " + nivel + ".");
    }

    /** Cuándo vence una venta al crédito de hoy, con el plazo que el cliente tiene hoy. */
    public static LocalDate vencimiento(Client c) {
        return LocalDate.now().plusDays(c.getPaymentTerms() != null ? c.getPaymentTerms() : 0);
    }

    /** Qué parte del límite quedaría usada, en %. Null si el cliente no tiene límite definido. */
    static @Nullable BigDecimal porcentaje(BigDecimal saldo, BigDecimal total, @Nullable BigDecimal limite) {
        if (limite == null || limite.signum() <= 0) return null;
        return saldo.add(total).multiply(CIEN).divide(limite, 3, RoundingMode.HALF_UP);
    }

    private static String q(BigDecimal v) {
        return "Q " + v.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
