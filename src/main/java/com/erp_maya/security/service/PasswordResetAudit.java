package com.erp_maya.security.service;

import com.erp_maya.audit.domain.AuditLog;
import com.erp_maya.security.domain.User;
import io.micronaut.core.annotation.Nullable;

/** Lo que Auditoría guarda cuando alguien recupera una contraseña: quién lo hizo y de quién era. */
public final class PasswordResetAudit {

    private PasswordResetAudit() {}

    /** `actor` es quien lo hizo; nulo si no se sabe. `owner`, el dueño de la contraseña. */
    public static AuditLog entry(@Nullable User actor, User owner, String action, String severity, String description) {
        AuditLog log = new AuditLog();
        log.setCompanyId(owner.getCompanyId());
        log.setUser(actor);
        log.setModule("users");
        log.setAction(action);
        log.setSeverity(severity);
        log.setDescription(description);
        log.setEntityRef(owner.getEmail());
        return log;
    }
}
