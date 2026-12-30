package com.erp_maya.pos.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.domain.ClientBalance;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.partner.service.ClientCreditPolicy;
import com.erp_maya.pos.dto.PosOptionsDtos;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.util.Locale;

/**
 * La venta al crédito en la caja: si se puede y lo que ve quien cobra. El límite y el
 * bloqueo los sigue revisando {@link ClientCreditPolicy}, como en cualquier venta.
 */
@Singleton
public class PosCreditService {

    /** Por qué no se le puede vender al crédito en la caja. */
    enum Freno {
        OFF, BLOCKED, NO_LIMIT;

        String codigo() { return name().toLowerCase(Locale.ROOT); }
    }

    private final PosOptions options;
    private final ClientRepository clients;
    private final ClientBalanceRepository balances;
    private final TenantContext tenant;

    public PosCreditService(PosOptions options, ClientRepository clients, ClientBalanceRepository balances, TenantContext tenant) {
        this.options = options;
        this.clients = clients;
        this.balances = balances;
        this.tenant = tenant;
    }

    @Transactional
    public PosOptionsDtos.Options options() {
        return new PosOptionsDtos.Options(options.credito(), options.creditoConLimite(),
                options.sinExistencia().name().toLowerCase(Locale.ROOT));
    }

    @Transactional
    public PosOptionsDtos.Credit credit(Long clientId) {
        Client c = clients.findByIdAndCompanyId(clientId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cliente " + clientId + " no encontrado"));
        BigDecimal limite = conLimite(c) ? c.getCreditLimit() : null;
        BigDecimal saldo = balances.findById(c.getId()).map(ClientBalance::getBalance).orElse(BigDecimal.ZERO);
        Freno freno = freno(c, options.credito(), options.creditoConLimite());
        return new PosOptionsDtos.Credit(c.getId(), limite, saldo, limite == null ? null : limite.subtract(saldo),
                c.getPaymentTerms() == null ? 0 : c.getPaymentTerms(), ClientCreditPolicy.vencimiento(c),
                freno == null, freno == null ? null : freno.codigo());
    }

    /** Antes de registrar una venta al crédito de la caja. */
    void revisar(Client c) {
        Freno freno = freno(c, options.credito(), options.creditoConLimite());
        if (freno == Freno.OFF) {
            throw new IllegalStateException("La caja no vende al crédito. Se activa en Configuración → Punto de venta.");
        }
        if (freno == Freno.NO_LIMIT) {
            throw new IllegalStateException(c.getName() + " no tiene límite de crédito: defínelo en su ficha de Clientes para venderle al crédito.");
        }
    }

    static Freno freno(Client c, boolean activo, boolean pideLimite) {
        if (!activo) return Freno.OFF;
        if (ClientCreditPolicy.BLOQUEADO.equals(c.getStatus())) return Freno.BLOCKED;
        return pideLimite && !conLimite(c) ? Freno.NO_LIMIT : null;
    }

    private static boolean conLimite(Client c) {
        return c.getCreditLimit() != null && c.getCreditLimit().signum() > 0;
    }
}
