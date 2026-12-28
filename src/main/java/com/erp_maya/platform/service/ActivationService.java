package com.erp_maya.platform.service;

import com.erp_maya.audit.repository.AuditLogRepository;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.platform.domain.UserInvitation;
import com.erp_maya.platform.repository.UserInvitationRepository;
import com.erp_maya.platform.security.PlatformException;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.security.service.PasswordEncoder;
import com.erp_maya.security.service.PasswordResetAudit;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.serde.annotation.Serdeable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.util.Map;

/**
 * El usuario abre su enlace en la app, ve a qué empresa entra y define su
 * contraseña: la primera (invitado) o una nueva porque olvidó la anterior. El
 * enlace sirve una sola vez.
 */
@Singleton
public class ActivationService {

    static final int MIN_PASSWORD = 8;
    /** Qué se le pide a una contraseña ({@link #passwordOk}). */
    public static final String PASSWORD_RULE = "Mínimo 8 caracteres, con letras y números";

    private final UserInvitationRepository invitations;
    private final UserRepository users;
    private final CompanyRepository companies;
    private final PasswordEncoder passwordEncoder;
    private final AuditLogRepository audit;

    public ActivationService(UserInvitationRepository invitations, UserRepository users,
                             CompanyRepository companies, PasswordEncoder passwordEncoder,
                             AuditLogRepository audit) {
        this.audit = audit;
        this.invitations = invitations;
        this.users = users;
        this.companies = companies;
        this.passwordEncoder = passwordEncoder;
    }

    /** `kind`: activation o reset, para que la pantalla diga lo que toca. */
    @Serdeable
    public record ActivationInfo(String kind, String name, String email, String companyName, String companyCode) {}

    @Serdeable
    public record ActivateRequest(@Nullable String token, @Nullable String password) {}

    /** Contraseña aceptable: 8+ caracteres, con letras y números. */
    public static boolean passwordOk(@Nullable String p) {
        return p != null && p.length() >= MIN_PASSWORD && p.chars().anyMatch(Character::isLetter)
                && p.chars().anyMatch(Character::isDigit);
    }

    @Transactional
    public ActivationInfo info(@Nullable String token) {
        return info(validar(token));
    }

    @Transactional
    public ActivationInfo activate(ActivateRequest req) {
        Valida v = validar(req.token());
        if (!passwordOk(req.password())) {
            throw new PlatformException(HttpStatus.BAD_REQUEST, "VALIDATION", "Revisa los campos marcados",
                    Map.of("password", PASSWORD_RULE));
        }
        User u = v.user();
        u.setPasswordHash(passwordEncoder.encode(req.password()));
        u.setStatus("active");
        users.update(u);
        v.invitation().setUsedAt(Instant.now());
        invitations.update(v.invitation());
        if (reset(v.invitation())) {
            audit.save(PasswordResetAudit.entry(u, u, "password_changed", "info",
                    "Cambió su contraseña con un enlace de recuperación"));
        }
        return info(v);
    }

    private static ActivationInfo info(Valida v) {
        return new ActivationInfo(v.invitation().getKind(), v.user().getName(), v.user().getEmail(),
                v.company().getName(), v.company().getCode());
    }

    private static boolean reset(@Nullable UserInvitation inv) {
        return inv != null && UserInvitation.RESET.equals(inv.getKind());
    }

    /** A quién le sirve cada enlace: activar, a un invitado; recuperar, a quien sigue activo. */
    static String statusFor(String kind) {
        return UserInvitation.RESET.equals(kind) ? "active" : "invited";
    }

    private static PlatformException invalido(@Nullable UserInvitation inv) {
        return new PlatformException(HttpStatus.GONE, "INVITATION_INVALID", reset(inv)
                ? "El enlace ya no es válido. Pide uno nuevo en «¿Olvidaste tu contraseña?»."
                : "El enlace ya no es válido. Pide uno nuevo al administrador de Stackline.", null);
    }

    private record Valida(UserInvitation invitation, User user, Company company) {}

    private Valida validar(@Nullable String token) {
        UserInvitation inv = token == null || token.isBlank() ? null
                : invitations.findByTokenHash(InvitationService.hash(token)).orElse(null);
        // Un solo mensaje para «no existe», «vencido» o «ya usado»: no se distingue a quien prueba tokens.
        if (inv == null || !inv.usable(Instant.now())) {
            throw invalido(inv);
        }
        User u = users.findByIdAndCompanyId(inv.getUserId(), inv.getCompanyId())
                .filter(x -> statusFor(inv.getKind()).equals(x.getStatus()))
                .orElseThrow(() -> invalido(inv));
        Company c = companies.findById(inv.getCompanyId()).orElseThrow();
        if (!CompanyRules.operates(c.getStatus())) {
            throw new PlatformException(HttpStatus.GONE, "COMPANY_DISABLED", "La empresa está suspendida. Contacta al administrador.", null);
        }
        return new Valida(inv, u, c);
    }
}
