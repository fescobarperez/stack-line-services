package com.erp_maya.security.service;

import com.erp_maya.audit.domain.AuditLog;
import com.erp_maya.audit.repository.AuditLogRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.common.TooManyAttemptsException;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.mail.service.MailService;
import com.erp_maya.platform.service.CompanyRules;
import com.erp_maya.platform.service.InvitationService;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.dto.AuthDtos;
import com.erp_maya.security.repository.UserRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.scheduling.TaskExecutors;
import jakarta.inject.Named;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;

/**
 * Recuperar la contraseña con un enlace de un solo uso, que abre la misma
 * pantalla que la activación de cuenta.
 *
 * Hay dos caminos: el usuario lo pide en el login y le llega con el correo de
 * su empresa, o un administrador lo genera en Usuarios y se lo entrega. El
 * segundo es el único si la empresa no tiene configurado el correo.
 */
@Singleton
public class PasswordResetService {

    private static final Logger LOG = LoggerFactory.getLogger(PasswordResetService.class);

    static final Duration BY_EMAIL = Duration.ofHours(1);
    /** Más largo: el administrador lo entrega en persona o por otro medio. */
    static final Duration BY_ADMIN = Duration.ofHours(24);

    private final CompanyRepository companies;
    private final UserRepository users;
    private final InvitationService invitations;
    private final MailService mail;
    private final AuditLogRepository audit;
    private final TenantContext tenant;
    private final ExecutorService background;

    private final AttemptLimiter byIp = new AttemptLimiter(20, Duration.ofMinutes(10));
    /** Que nadie pueda llenarle el buzón a otro. */
    private final AttemptLimiter byUser = new AttemptLimiter(3, Duration.ofHours(1));

    public PasswordResetService(CompanyRepository companies, UserRepository users, InvitationService invitations,
                                MailService mail, AuditLogRepository audit, TenantContext tenant,
                                @Named(TaskExecutors.BLOCKING) ExecutorService background) {
        this.companies = companies;
        this.users = users;
        this.invitations = invitations;
        this.mail = mail;
        this.audit = audit;
        this.tenant = tenant;
        this.background = background;
    }

    /**
     * Lo pide el usuario en el login. La respuesta depende solo de la empresa:
     * nunca dice si ese correo tiene cuenta. Por eso el resto va aparte, sin
     * esperarlo: lo que tarda un envío también lo delataría.
     */
    public AuthDtos.PasswordResetResponse request(AuthDtos.PasswordResetRequest req, @Nullable String ip) {
        String origen = ip == null ? "" : ip;
        Instant now = Instant.now();
        if (byIp.blocked(origen, now)) {
            throw new TooManyAttemptsException("Demasiados intentos. Prueba de nuevo en unos minutos.");
        }
        byIp.add(origen, now);
        Company c = companies.findByCode(req.companyCode().trim())
                .orElseThrow(() -> new ResourceNotFoundException("Código de empresa no encontrado."));
        if (!CompanyRules.operates(c.getStatus())) {
            throw new IllegalStateException("La empresa está suspendida. Contacta al administrador.");
        }
        boolean byEmail = mail.activo(c.getId());
        if (byEmail) {
            Long companyId = c.getId();
            String company = c.getName();
            String email = req.email().trim();
            background.submit(() -> send(companyId, company, email, ip));
        }
        return new AuthDtos.PasswordResetResponse(byEmail);
    }

    private void send(Long companyId, String company, String email, @Nullable String ip) {
        try {
            User u = users.findByCompanyIdAndEmail(companyId, email)
                    .filter(x -> "active".equals(x.getStatus())).orElse(null);
            Instant now = Instant.now();
            if (u == null || byUser.blocked(u.getId().toString(), now)) return;
            byUser.add(u.getId().toString(), now);

            var link = invitations.issueReset(u.getId(), companyId, u.getEmail(), u.getName(), BY_EMAIL);
            MailService.Resultado r = mail.enviarDe(companyId, u.getEmail(),
                    "Cambia tu contraseña · " + company, body(u.getName(), company, link.url()));
            AuditLog log = PasswordResetAudit.entry(u, u, "password_reset_requested", r.ok() ? "info" : "warning", r.ok()
                    ? "Pidió recuperar su contraseña; el enlace salió a su correo"
                    : "Pidió recuperar su contraseña, pero el correo no salió: " + r.mensaje());
            log.setIpAddress(ip);
            audit.save(log);
        } catch (RuntimeException e) {
            // Nadie espera esta respuesta: sin esto el fallo se perdería.
            LOG.error("No se pudo procesar la recuperación de contraseña de la empresa {}", companyId, e);
        }
    }

    /** Lo genera un administrador en Usuarios. La contraseña actual sirve hasta que se use el enlace. */
    @Transactional
    public InvitationService.Invitation link(Long userId, @Nullable Long adminId) {
        Long companyId = tenant.getCompanyId();
        User u = users.findByIdAndCompanyId(userId, companyId)
                .filter(x -> !ServiceTokenService.STATUS_SYSTEM.equals(x.getStatus()))
                .orElseThrow(() -> new ResourceNotFoundException("Usuario " + userId + " no encontrado"));
        if (!"active".equals(u.getStatus())) {
            throw new IllegalStateException("El usuario no está activo. Actívalo antes de darle un enlace.");
        }
        User admin = adminId == null ? null : users.findByIdAndCompanyId(adminId, companyId).orElse(null);
        var link = invitations.issueReset(u.getId(), companyId, u.getEmail(),
                admin == null ? "Administrador" : admin.getName(), BY_ADMIN);
        audit.save(PasswordResetAudit.entry(admin, u, "password_link_created", "warning",
                "Generó un enlace para que " + u.getName() + " cambie su contraseña"));
        return link;
    }

    static String body(String name, String company, String url) {
        return """
            <div style="font-family:Arial,Helvetica,sans-serif;color:#222;font-size:14px;max-width:560px">
              <p>Hola, %s:</p>
              <p>Alguien pidió cambiar la contraseña de tu cuenta de <strong>%s</strong> en Stackline.</p>
              <p style="margin:22px 0">
                <a href="%s" style="background:#8B2E4A;color:#fff;text-decoration:none;padding:11px 20px;border-radius:20px">Crear una contraseña nueva</a>
              </p>
              <p>El enlace vence en una hora y sirve una sola vez.</p>
              <p style="color:#6B6A70">Si no fuiste tú, ignora este correo: tu contraseña no cambia.</p>
            </div>
            """.formatted(esc(name), esc(company), esc(url));
    }

    /** Los nombres los escribe una persona: pueden traer &lt; o &amp;. */
    private static String esc(@Nullable String v) {
        return v == null ? "" : v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
