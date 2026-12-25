package com.erp_maya.loyalty.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.loyalty.domain.LoyaltyAccount;
import com.erp_maya.loyalty.domain.LoyaltyMovement;
import com.erp_maya.loyalty.dto.LoyaltyDtos;
import com.erp_maya.loyalty.repository.LoyaltyAccountRepository;
import com.erp_maya.loyalty.repository.LoyaltyMovementRepository;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.sequence.service.DocumentSequenceService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;

/**
 * Programa de lealtad: inscribir clientes, ver sus puntos y ajustarlos a mano.
 * Los puntos de las compras los mueve {@link SaleLoyaltyService}.
 */
@Singleton
public class LoyaltyService {

    /** Corrige el saldo: también mueve lo ganado, así que puede cambiar el nivel. */
    private static final String AJUSTE = "ajuste";
    private static final String BONO = "bonus";
    /** Correlativo de los números de miembro: MEM-000001. */
    private static final String SERIE = "MEMBER";

    private final LoyaltyAccountRepository accounts;
    private final LoyaltyMovementRepository movements;
    private final LoyaltyProgramService programs;
    private final ClientRepository clients;
    private final DocumentSequenceService sequences;
    private final TenantContext tenant;

    public LoyaltyService(LoyaltyAccountRepository accounts, LoyaltyMovementRepository movements,
                          LoyaltyProgramService programs, ClientRepository clients,
                          DocumentSequenceService sequences, TenantContext tenant) {
        this.accounts = accounts;
        this.movements = movements;
        this.programs = programs;
        this.clients = clients;
        this.sequences = sequences;
        this.tenant = tenant;
    }

    /** Todas las cuentas, o la de un cliente (la consulta la caja al elegirlo). */
    @Transactional
    public List<LoyaltyDtos.AccountResponse> list(@Nullable Long clientId) {
        Long companyId = tenant.getCompanyId();
        LoyaltyDtos.Program p = programs.load(companyId);
        return accounts.listar(companyId, clientId).stream().map(a -> toAccount(a, p)).toList();
    }

    @Transactional
    public LoyaltyDtos.AccountResponse get(Long id) {
        return toAccount(find(id), programs.load(tenant.getCompanyId()));
    }

    @Transactional
    public LoyaltyDtos.AccountResponse create(LoyaltyDtos.AccountRequest req) {
        Long companyId = tenant.getCompanyId();
        Client c = clients.findByIdAndCompanyId(req.clientId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Cliente " + req.clientId() + " no encontrado"));
        accounts.findFirstByCompanyIdAndClientIdOrderById(companyId, c.getId()).ifPresent(a -> {
            throw new IllegalStateException(c.getName() + " ya está inscrito con el número " + a.getMemberCode() + ".");
        });
        String codigo = req.memberCode() == null ? "" : req.memberCode().trim();
        if (!codigo.isEmpty() && accounts.existsByCompanyIdAndMemberCode(companyId, codigo)) {
            throw new IllegalStateException("El número de miembro " + codigo + " ya está en uso.");
        }

        LoyaltyDtos.Program p = programs.load(companyId);
        LoyaltyAccount a = new LoyaltyAccount();
        a.setCompanyId(companyId);
        a.setClient(c);
        a.setMemberCode(codigo.isEmpty() ? sequences.next(SERIE, "A") : codigo);
        a.setName(c.getName());
        a.setNit(c.getNit());
        a.setPhone(c.getPhone());
        a.setEmail(c.getEmail());
        a.setTier(LoyaltyRules.nivel(p, 0).code());
        a.setJoinDate(req.joinDate() != null ? req.joinDate() : LocalDate.now());
        return toAccount(accounts.save(a), p);
    }

    @Transactional
    public List<LoyaltyDtos.MovementResponse> movements(Long accountId) {
        find(accountId);
        return movements.findByCompanyIdAndAccountIdOrderByIdDesc(tenant.getCompanyId(), accountId)
                .stream().map(LoyaltyService::toMovement).toList();
    }

    /** Los movimientos de toda la empresa, los más recientes primero. */
    @Transactional
    public Page<LoyaltyDtos.MovementResponse> recent(Pageable pageable) {
        return movements.recientes(tenant.getCompanyId(), pageable).map(LoyaltyService::toMovement);
    }

    /** Registra un ajuste a mano y actualiza el saldo de la cuenta. */
    @Transactional
    public LoyaltyDtos.MovementResponse addMovement(Long accountId, LoyaltyDtos.MovementRequest req) {
        Long companyId = tenant.getCompanyId();
        accounts.lockFor(companyId, accountId);
        LoyaltyAccount account = find(accountId);
        String tipo = req.movementType().trim().toLowerCase(Locale.ROOT);
        int puntos = req.points();
        if (!tipo.equals(BONO) && !tipo.equals(AJUSTE)) {
            throw new IllegalStateException("Los puntos de una compra los registra la venta; a mano solo se hacen bonos y ajustes.");
        }
        if (puntos == 0 || tipo.equals(BONO) && puntos < 0) {
            throw new IllegalStateException("Indica cuántos puntos sumar o restar.");
        }
        if (puntos < 0 && account.getPointsBalance() + puntos < 0) {
            throw new IllegalStateException("La cuenta tiene " + account.getPointsBalance()
                    + " puntos: no se le pueden restar " + -puntos + ".");
        }

        LoyaltyMovement m = new LoyaltyMovement();
        m.setCompanyId(companyId);
        m.setAccount(account);
        m.setMovementType(tipo);
        m.setPoints(puntos);
        m.setReference(req.reference());
        m.setAmount(BigDecimal.ZERO);
        m.setMovementDate(LocalDate.now());
        LoyaltyMovement saved = movements.save(m);

        account.setPointsBalance(account.getPointsBalance() + puntos);
        account.setPointsEarned(Math.max(0, account.getPointsEarned() + puntos));
        account.setLastActivityDate(LocalDate.now());
        account.setTier(LoyaltyRules.nivel(programs.load(companyId), account.getPointsEarned()).code());
        return toMovement(saved);
    }

    private LoyaltyAccount find(Long id) {
        return accounts.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Cuenta de lealtad " + id + " no encontrada"));
    }

    private static LoyaltyDtos.AccountResponse toAccount(LoyaltyAccount a, LoyaltyDtos.Program p) {
        // Los datos de la ficha mandan; la copia de la cuenta solo queda para
        // las que se crearon sin cliente.
        Client c = a.getClient();
        boolean vencen = p.expiryMonths() > 0 && a.getPointsBalance() > 0;
        return new LoyaltyDtos.AccountResponse(a.getId(), a.getMemberCode(),
                c != null ? c.getId() : null, c != null ? c.getName() : a.getName(), c != null ? c.getNit() : a.getNit(),
                c != null ? c.getPhone() : a.getPhone(), c != null ? c.getEmail() : a.getEmail(),
                a.getPointsBalance(), a.getTotalSpent(), LoyaltyRules.nivel(p, a.getPointsEarned()).code(),
                a.getJoinDate(), a.getLastPurchaseDate(), a.getPointsEarned(), a.getPointsRedeemed(),
                // Vence quien lleva MÁS de los meses configurados sin actividad.
                vencen ? a.getLastActivityDate().plusMonths(p.expiryMonths()).plusDays(1) : null);
    }

    private static LoyaltyDtos.MovementResponse toMovement(LoyaltyMovement m) {
        return new LoyaltyDtos.MovementResponse(m.getId(),
                m.getAccount() != null ? m.getAccount().getId() : null,
                m.getMovementType(), m.getPoints(),
                m.getSale() != null ? m.getSale().getId() : null,
                m.getReference(), m.getAmount(), m.getMovementDate());
    }
}
