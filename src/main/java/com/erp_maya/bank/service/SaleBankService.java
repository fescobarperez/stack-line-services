package com.erp_maya.bank.service;

import com.erp_maya.accounting.domain.JournalEntry;
import com.erp_maya.accounting.repository.JournalEntryRepository;
import com.erp_maya.accounting.service.PostingCase;
import com.erp_maya.accounting.service.PostingService;
import com.erp_maya.bank.domain.BankMovement;
import com.erp_maya.bank.dto.BankDtos;
import com.erp_maya.bank.repository.BankAccountRepository;
import com.erp_maya.bank.repository.BankMovementRepository;
import com.erp_maya.common.TenantContext;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.service.SalePaymentRules;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/**
 * Lo cobrado con tarjeta o por transferencia llega al banco.
 *
 * La venta carga todo a Caja. Si la empresa marcó a qué cuenta bancaria entra ese
 * medio (Bancos y Cuentas), aquí pasa de Caja a ese banco con su movimiento, que es
 * lo que se concilia. Sin cuenta marcada se queda en Caja, como siempre.
 *
 * Si la plantilla de venta de la empresa ya separa ese medio, la venta misma lo llevó a
 * su cuenta: aquí solo queda el movimiento del banco, sin una segunda partida.
 */
@Singleton
public class SaleBankService {

    private static final String ORIGEN = "sale_bank";

    private final BankAccountRepository accounts;
    private final BankMovementRepository movements;
    private final BankService banks;
    private final PostingService posting;
    private final JournalEntryRepository entries;
    private final TenantContext tenant;

    public SaleBankService(BankAccountRepository accounts, BankMovementRepository movements, BankService banks,
                           PostingService posting, JournalEntryRepository entries, TenantContext tenant) {
        this.entries = entries;
        this.accounts = accounts;
        this.movements = movements;
        this.banks = banks;
        this.posting = posting;
        this.tenant = tenant;
    }

    /**
     * Manda al banco lo que le toca de un documento.
     *
     * @param medios cuánto se pagó por cada medio; negativo si es dinero que se devuelve
     */
    @Transactional
    public void registrar(Sale doc, Map<String, BigDecimal> medios) {
        Long companyId = tenant.getCompanyId();
        BigDecimal tarjeta = medios.getOrDefault(SalePaymentRules.TARJETA, BigDecimal.ZERO);
        if (tarjeta.signum() != 0) {
            accounts.findByCompanyIdAndReceivesCardTrue(companyId)
                    .ifPresent(a -> mover(a.getId(), tarjeta, doc, "Tarjeta", !separado(SalePaymentRules.TARJETA)));
        }
        BigDecimal transferencia = medios.getOrDefault(SalePaymentRules.TRANSFERENCIA, BigDecimal.ZERO);
        if (transferencia.signum() != 0) {
            accounts.findByCompanyIdAndReceivesTransferTrue(companyId)
                    .ifPresent(a -> mover(a.getId(), transferencia, doc, "Transferencia", !separado(SalePaymentRules.TRANSFERENCIA)));
        }
    }

    /**
     * Deshace lo que movió un documento que se anula: el movimiento contrario en la misma
     * cuenta, aunque hoy sea otra la que recibe. El original no se toca; pudo conciliarse.
     */
    @Transactional
    public void deshacer(Sale doc) {
        for (BankMovement m : List.copyOf(movements.findByCompanyIdAndSaleId(tenant.getCompanyId(), doc.getId()))) {
            mover(m.getBankAccount().getId(), m.getAmount().negate(), doc, "Anulación", false);
            // Su partida se devuelve con el espejo: así vuelve a las cuentas de aquel día.
            for (JournalEntry e : List.copyOf(entries.findByCompanyIdAndSourceTypeAndSourceId(tenant.getCompanyId(), ORIGEN, m.getId()))) {
                if (!"void".equals(e.getStatus())) posting.reverse(e.getId(), "Anulación " + doc.getDocNumber());
            }
        }
    }

    /** ¿La plantilla de la venta de contado ya manda ese medio a su propia cuenta? */
    private boolean separado(String medio) {
        return posting.templateFor(PostingCase.POS_VENTA_CONTADO).stream().flatMap(t -> t.getLines().stream())
                .anyMatch(l -> l.amountKeys().contains(medio));
    }

    private void mover(Long cuenta, BigDecimal monto, Sale doc, String que, boolean conPartida) {
        String numero = doc.getDocNumber();
        String cliente = doc.getClient() == null ? null : doc.getClient().getName();
        LocalDate hoy = LocalDate.now();
        String texto = que + " " + numero + (cliente == null ? "" : " · " + cliente);
        BankDtos.MovementResponse m = banks.addMovement(cuenta, new BankDtos.MovementRequest(monto,
                monto.signum() > 0 ? BankMovement.DEPOSITO : BankMovement.RETIRO, texto, numero, hoy, doc.getId()));
        if (!conPartida) return;
        posting.postCase(PostingCase.POS_COBRO_BANCO, ORIGEN, m.id(), hoy, texto, numero, cliente,
                Map.of("monto", monto), banks.glAccountFor(cuenta), null);
    }
}
