package com.erp_maya.notification.controller;

import com.erp_maya.notification.dto.NotificationDtos.Notification;
import com.erp_maya.notification.service.NotificationService;
import com.erp_maya.security.permission.RolePermissions;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.security.authentication.Authentication;

import java.util.List;

/** Notificaciones derivadas (alertas en tiempo real), solo las que le tocan a quien pregunta. */
@Controller("/api/notifications")
public class NotificationController {

    private final NotificationService service;

    public NotificationController(NotificationService service) {
        this.service = service;
    }

    @Get
    public List<Notification> list(@Nullable Authentication authentication) {
        Object id = authentication == null ? null : authentication.getAttributes().get("userId");
        return service.list(id == null ? null : Long.valueOf(id.toString()), RolePermissions.of(authentication));
    }
}
