package com.erp_maya.authorization.service;

import com.erp_maya.authorization.domain.*;
import com.erp_maya.authorization.dto.AuthorizationDtos;
import com.erp_maya.authorization.repository.AuthorizationRepositories.*;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.security.service.PasswordEncoder;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Motor de autorizaciones. Genérico: no sabe qué es un descuento.
 *
 * Un módulo consumidor solo hace tres cosas:
 *   1. evaluate(...)  ¿hace falta autorización y de qué nivel?
 *   2. create(...)    la pide (aprobada al vuelo con PIN, o pendiente en bandeja)
 *   3. resolve(...)   alguien decide
 *
 * Quién puede aprobar: cualquier usuario con rango >= el que exige la regla y
 * con alcance sobre la sucursal de la solicitud. No hace falta que sea el jefe
 * directo —"basta con que sea un superior"—, y nunca puede ser el solicitante.
 */
@Singleton
public class AuthorizationService {

    private static final String PENDING = "pending";
    private static final Set<String> RESUELTAS = Set.of("approved", "rejected", "cancelled");
    private static final int MAXIMO_POR_PAGINA = 100;
    private static final BigDecimal PORCENTAJE_MAXIMO = new BigDecimal("999.999");

    private final Types types;
    private final Rules rules;
    private final Levels levels;
    private final Requests requests;
    private final Steps steps;
    private final UserBranches userBranches;
    private final UserRepository users;
    private final BranchRepository branches;
    private final PasswordEncoder passwords;
    private final TenantContext tenant;

    public AuthorizationService(Types types, Rules rules, Levels levels, Requests requests,
                                Steps steps, UserBranches userBranches, UserRepository users,
                                BranchRepository branches, PasswordEncoder passwords, TenantContext tenant) {
        this.types = types; this.rules = rules; this.levels = levels;
        this.requests = requests; this.steps = steps; this.userBranches = userBranches;
        this.users = users; this.branches = branches; this.passwords = passwords; this.tenant = tenant;
    }

    // ── 1. Evaluación ────────────────────────────────────────────────────
    @Transactional
    public AuthorizationDtos.EvaluateResponse evaluate(AuthorizationDtos.EvaluateRequest req) {
        Long companyId = tenant.getCompanyId();
        AuthorizationType type = type(companyId, req.type());
        if (!Boolean.TRUE.equals(type.getActive())) {
            return new AuthorizationDtos.EvaluateResponse(false, null, null, null, null,
                    type.getResolutionMode(), "El tipo está inactivo");
        }
        AuthorizationRule rule = matchRule(companyId, type.getId(), req.amount(), req.currency(), req.percent());
        if (rule == null) {
            return new AuthorizationDtos.EvaluateResponse(false, null, null, null, null,
                    type.getResolutionMode(), "Ninguna regla aplica: no requiere autorización");
        }
        AuthorizationLevel level = levels.findByIdAndCompanyId(rule.getLevelId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Nivel " + rule.getLevelId() + " no encontrado"));
        return new AuthorizationDtos.EvaluateResponse(true, rule.getId(),
                level.getId(), level.getName(), level.getRank(),
                type.getResolutionMode(), "Requiere " + level.getName());
    }

    /**
     * La banda que aplica. Se compara contra el valor de la unidad de la regla:
     * las de 'percent' miran el porcentaje, las de 'amount' el monto. Si varias
     * encajan gana la de mayor rango exigido: el umbral más estricto manda.
     */
    private AuthorizationRule matchRule(Long companyId, Long typeId,
                                        BigDecimal amount, String currency, BigDecimal percent) {
        AuthorizationRule best = null; short bestRank = -1;
        for (AuthorizationRule r : rules.findByCompanyIdAndTypeIdAndActiveTrue(companyId, typeId)) {
            BigDecimal value = "percent".equals(r.getUnit()) ? percent : amount;
            if (value == null) continue;
            // Un umbral en dinero solo compara contra la misma moneda. Sin
            // conversión todavía: cuando existan tipos de cambio, aquí entra.
            if ("amount".equals(r.getUnit()) && currency != null
                    && r.getCurrency() != null && !r.getCurrency().equals(currency)) continue;
            if (value.compareTo(r.getMinValue()) <= 0) continue;
            if (r.getMaxValue() != null && value.compareTo(r.getMaxValue()) > 0) continue;
            Short rank = levels.findByIdAndCompanyId(r.getLevelId(), companyId)
                    .map(AuthorizationLevel::getRank).orElse((short) 0);
            if (rank > bestRank) { best = r; bestRank = rank; }
        }
        return best;
    }

    // ── 2. Alta ──────────────────────────────────────────────────────────
    @Transactional
    public AuthorizationDtos.Response create(AuthorizationDtos.CreateRequest req, Long requesterId) {
        Long companyId = tenant.getCompanyId();
        AuthorizationType type = type(companyId, req.type());
        AuthorizationRule rule = matchRule(companyId, type.getId(), req.amount(), req.currency(), req.percent());
        if (rule == null) {
            throw new IllegalStateException("Esta operación no requiere autorización");
        }

        AuthorizationRequest r = new AuthorizationRequest();
        r.setCompanyId(companyId);
        r.setTypeId(type.getId());
        r.setRuleId(rule.getId());
        r.setRequestedBy(requesterId);
        r.setBranchId(req.branchId());
        r.setAmount(req.amount());
        r.setCurrency(req.currency());
        r.setPercent(guardable(req.percent()));
        r.setPayload(req.payload() != null ? req.payload() : "{}");
        r.setReference(req.reference());
        r.setStatus(PENDING);

        boolean inPlace = req.approverEmail() != null && !req.approverEmail().isBlank();
        if (inPlace && "tray".equals(type.getResolutionMode())) {
            throw new IllegalStateException("El tipo " + type.getCode() + " solo se resuelve por bandeja");
        }
        if (!inPlace && "pin".equals(type.getResolutionMode())) {
            throw new IllegalStateException("El tipo " + type.getCode() + " requiere autorización en sitio");
        }
        r.setResolutionMode(inPlace ? "pin" : "tray");
        AuthorizationRequest saved = requests.save(r);

        if (inPlace) {
            // Resolución en el mismo acto: el aprobador teclea su credencial.
            decide(saved, rule, req.approverEmail(), req.approverPassword(), "approved", req.approverComment(), requesterId);
        }
        return toResponse(saved);
    }

    // ── 3. Resolución ────────────────────────────────────────────────────
    @Transactional
    public AuthorizationDtos.Response resolve(Long id, AuthorizationDtos.ResolveRequest req, Long actingUserId) {
        Long companyId = tenant.getCompanyId();
        AuthorizationRequest r = requests.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Solicitud " + id + " no encontrada"));
        if (!PENDING.equals(r.getStatus())) {
            throw new IllegalStateException("La solicitud ya está " + r.getStatus());
        }
        AuthorizationRule rule = r.getRuleId() == null ? null
                : rules.findByIdAndCompanyId(r.getRuleId(), companyId).orElse(null);
        decide(r, rule, req.approverEmail(), req.approverPassword(), req.decision(), req.comment(), actingUserId);
        return toResponse(r);
    }

    /**
     * Retira una solicitud pendiente. Solo quien la pidió: el aprobador
     * rechaza, no cancela. Así la bandeja no se queda con lo que ya nadie va a
     * registrar (por ejemplo, la operación que el usuario descartó en TINO).
     */
    @Transactional
    public AuthorizationDtos.Response cancel(Long id, Long actingUserId) {
        Long companyId = tenant.getCompanyId();
        AuthorizationRequest r = requests.findByIdAndCompanyId(id, companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Solicitud " + id + " no encontrada"));
        if (!r.getRequestedBy().equals(actingUserId)) {
            throw new IllegalStateException("Solo quien pidió la autorización puede cancelarla");
        }
        if (!PENDING.equals(r.getStatus())) {
            throw new IllegalStateException("La solicitud ya está " + r.getStatus());
        }
        r.setStatus("cancelled");
        r.setResolvedAt(Instant.now());
        requests.update(r);
        return toResponse(r);
    }

    /**
     * Valida al aprobador y sella la decisión. Con credencial (PIN) valida
     * contraseña; sin ella, el aprobador es el usuario autenticado (bandeja).
     */
    private void decide(AuthorizationRequest r, AuthorizationRule rule,
                        String approverEmail, String approverPassword,
                        String decision, String comment, Long actingUserId) {
        Long companyId = r.getCompanyId();
        User approver;
        if (approverEmail != null && !approverEmail.isBlank()) {
            approver = users.findByCompanyIdAndEmail(companyId, approverEmail)
                    .orElseThrow(() -> new IllegalStateException("Credenciales de autorización inválidas"));
            if (approverPassword == null
                    || !passwords.matches(approverPassword, approver.getPasswordHash())) {
                throw new IllegalStateException("Credenciales de autorización inválidas");
            }
        } else {
            approver = users.findByIdAndCompanyId(actingUserId, companyId)
                    .orElseThrow(() -> new IllegalStateException("Aprobador no identificado"));
        }
        if (!"active".equals(approver.getStatus())) {
            throw new IllegalStateException("El usuario autorizador está inactivo");
        }
        if (approver.getId().equals(r.getRequestedBy())) {
            throw new IllegalStateException("No puedes autorizar tu propia solicitud");
        }
        requireAuthority(approver, rule, r.getBranchId(), companyId);

        AuthorizationStep step = new AuthorizationStep();
        step.setCompanyId(companyId);
        step.setRequestId(r.getId());
        step.setApproverId(approver.getId());
        step.setDecision("rejected".equals(decision) ? "rejected" : "approved");
        step.setComment(comment == null || comment.isBlank() ? null : comment.trim());
        steps.save(step);

        r.setStatus(step.getDecision());
        r.setResolvedAt(Instant.now());
        requests.update(r);
    }

    /** Rango suficiente y alcance sobre la sucursal. */
    private void requireAuthority(User approver, AuthorizationRule rule, Long branchId, Long companyId) {
        String motivo = sinAutoridad(approver, rule, branchId, companyId);
        if (motivo != null) throw new IllegalStateException(motivo);
    }

    /** Por qué no puede autorizarla, o null si puede. */
    private String sinAutoridad(User approver, AuthorizationRule rule, Long branchId, Long companyId) {
        if (rule != null) {
            short needed = levels.findByIdAndCompanyId(rule.getLevelId(), companyId)
                    .map(AuthorizationLevel::getRank).orElse((short) 0);
            short has = approver.getAuthLevelId() == null ? -1
                    : levels.findByIdAndCompanyId(approver.getAuthLevelId(), companyId)
                        .map(AuthorizationLevel::getRank).orElse((short) -1);
            if (has < needed) {
                return "El usuario no tiene nivel suficiente para autorizar esto";
            }
        }
        if (branchId != null && !userBranches.existsByUserIdAndBranchId(approver.getId(), branchId)) {
            return "El usuario no tiene alcance sobre esta sucursal";
        }
        return null;
    }

    // ── Consultas ────────────────────────────────────────────────────────
    @Transactional
    public List<AuthorizationDtos.Response> pending() {
        Long companyId = tenant.getCompanyId();
        return toResponses(companyId, requests.findByCompanyIdAndStatusOrderByIdDesc(companyId, PENDING));
    }

    /** Las pendientes que ese usuario sí puede resolver: no las suyas, y con su nivel y sus sucursales. */
    @Transactional
    public List<AuthorizationDtos.Response> pendientesPara(Long userId) {
        Long companyId = tenant.getCompanyId();
        User u = userId == null ? null : users.findByIdAndCompanyId(userId, companyId).orElse(null);
        if (u == null || u.getAuthLevelId() == null) return List.of();
        return toResponses(companyId, requests.findByCompanyIdAndStatusOrderByIdDesc(companyId, PENDING).stream()
                .filter(r -> !userId.equals(r.getRequestedBy()))
                .filter(r -> sinAutoridad(u, r.getRuleId() == null ? null
                        : rules.findByIdAndCompanyId(r.getRuleId(), companyId).orElse(null), r.getBranchId(), companyId) == null)
                .toList());
    }

    /** Lo que pidió ese usuario y alguien decidió desde `desde` por la bandeja (en sitio ya vio la respuesta). */
    @Transactional
    public List<AuthorizationDtos.Response> resueltasPara(Long userId, Instant desde) {
        if (userId == null) return List.of();
        Long companyId = tenant.getCompanyId();
        return toResponses(companyId, requests
                .findByCompanyIdAndRequestedByAndResolvedAtAfterOrderByResolvedAtDesc(companyId, userId, desde).stream()
                .filter(r -> "tray".equals(r.getResolutionMode()) && !"cancelled".equals(r.getStatus())).toList());
    }

    /**
     * Las ya resueltas. Quien tiene nivel de autoridad ve las de toda la
     * empresa; los demás, solo las que pidieron ellos.
     */
    @Transactional
    public Page<AuthorizationDtos.Response> history(String status, int page, int size, Long actingUserId) {
        if (!RESUELTAS.contains(status)) {
            throw new IllegalStateException("El historial se consulta por 'approved', 'rejected' o 'cancelled'");
        }
        Long companyId = tenant.getCompanyId();
        Pageable pagina = Pageable.from(Math.max(0, page), Math.max(1, Math.min(size, MAXIMO_POR_PAGINA)));
        boolean autoriza = users.findByIdAndCompanyId(actingUserId, companyId)
                .map(User::getAuthLevelId).isPresent();
        Page<AuthorizationRequest> filas = autoriza
                ? requests.findByCompanyIdAndStatusOrderByResolvedAtDescAndIdDesc(companyId, status, pagina)
                : requests.findByCompanyIdAndStatusAndRequestedByOrderByResolvedAtDescAndIdDesc(
                        companyId, status, actingUserId, pagina);
        return Page.of(toResponses(companyId, filas.getContent()), pagina, filas.getTotalSize());
    }

    @Transactional
    public AuthorizationDtos.Response get(Long id) {
        return toResponse(requests.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Solicitud " + id + " no encontrada")));
    }

    private AuthorizationType type(Long companyId, String code) {
        return types.findByCompanyIdAndCode(companyId, code)
                .orElseThrow(() -> new ResourceNotFoundException("Tipo de autorización '" + code + "' no configurado"));
    }

    private AuthorizationDtos.Response toResponse(AuthorizationRequest r) {
        return toResponses(r.getCompanyId(), List.of(r)).get(0);
    }

    /** Resuelve los nombres de toda la lista de una vez, no con cinco consultas por fila. */
    private List<AuthorizationDtos.Response> toResponses(Long companyId, List<AuthorizationRequest> filas) {
        if (filas.isEmpty()) return List.of();
        Map<Long, AuthorizationType> tipos = porId(types.findByCompanyIdOrderByNameAsc(companyId), AuthorizationType::getId);
        Map<Long, AuthorizationRule> reglas = porId(rules.findByCompanyId(companyId), AuthorizationRule::getId);
        Map<Long, AuthorizationLevel> niveles = porId(levels.findByCompanyIdOrderByRankAsc(companyId), AuthorizationLevel::getId);
        Map<Long, Branch> sucursales = porId(branches.findByCompanyId(companyId), Branch::getId);
        Map<Long, List<AuthorizationStep>> pasos = steps
                .findByRequestIdInOrderByIdAsc(filas.stream().map(AuthorizationRequest::getId).toList())
                .stream().collect(Collectors.groupingBy(AuthorizationStep::getRequestId));
        Set<Long> personas = Stream.concat(
                filas.stream().map(AuthorizationRequest::getRequestedBy),
                pasos.values().stream().flatMap(List::stream).map(AuthorizationStep::getApproverId))
                .collect(Collectors.toSet());
        Map<Long, User> usuarios = porId(users.findByCompanyIdAndIdIn(companyId, personas), User::getId);

        return filas.stream().map(r -> {
            AuthorizationType t = tipos.get(r.getTypeId());
            AuthorizationRule rule = r.getRuleId() == null ? null : reglas.get(r.getRuleId());
            AuthorizationLevel level = rule == null ? null : niveles.get(rule.getLevelId());
            Branch sucursal = r.getBranchId() == null ? null : sucursales.get(r.getBranchId());
            List<AuthorizationDtos.StepResponse> decisiones = pasos.getOrDefault(r.getId(), List.of())
                    .stream().map(s -> new AuthorizationDtos.StepResponse(s.getId(), s.getApproverId(),
                            nombre(usuarios, s.getApproverId()),
                            s.getDecision(), s.getComment(), s.getCreatedAt())).toList();
            return new AuthorizationDtos.Response(r.getId(),
                    t != null ? t.getCode() : null, t != null ? t.getName() : null, r.getRuleId(),
                    r.getRequestedBy(), nombre(usuarios, r.getRequestedBy()),
                    r.getBranchId(), sucursal != null ? sucursal.getName() : null,
                    r.getAmount(), r.getCurrency(), r.getPercent(), r.getPayload(),
                    r.getStatus(), r.getResolutionMode(), r.getReference(),
                    level != null ? level.getId() : null, level != null ? level.getName() : null,
                    r.getCreatedAt(), r.getResolvedAt(), decisiones, r.getUsedAt(), r.getUsedFor());
        }).toList();
    }

    /** La columna llega a 999.999 %: de ahí en adelante solo se sabe que es más. */
    static BigDecimal guardable(BigDecimal porcentaje) {
        return porcentaje == null ? null : porcentaje.min(PORCENTAJE_MAXIMO);
    }

    private static String nombre(Map<Long, User> usuarios, Long id) {
        User u = usuarios.get(id);
        return u == null ? null : u.getName();
    }

    private static <T> Map<Long, T> porId(List<T> lista, Function<T, Long> id) {
        return lista.stream().collect(Collectors.toMap(id, Function.identity()));
    }
}
