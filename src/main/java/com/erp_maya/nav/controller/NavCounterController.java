package com.erp_maya.nav.controller;

import com.erp_maya.nav.dto.NavCounters;
import com.erp_maya.nav.service.NavCounterService;
import com.erp_maya.security.service.PresenceService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.security.authentication.Authentication;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Contadores de pendientes para el menú lateral de maya-ui. */
@Controller("/api/nav")
public class NavCounterController {

    private static final Logger log = LoggerFactory.getLogger(NavCounterController.class);

    private final NavCounterService service;
    private final PresenceService presence;

    public NavCounterController(NavCounterService service, PresenceService presence) {
        this.service = service;
        this.presence = presence;
    }

    @Get("/counters")
    public NavCounters counters(@Nullable Authentication authentication) {
        anotarPresencia(authentication);
        return service.counters();
    }

    /** La app pide esto cada minuto: sirve de señal de que la persona sigue conectada. */
    private void anotarPresencia(@Nullable Authentication auth) {
        if (auth == null) return;
        try {
            presence.latido(largo(auth.getAttributes().get("companyId")), largo(auth.getAttributes().get("userId")));
        } catch (RuntimeException e) {
            // El menú no puede quedarse sin contadores por esto.
            log.warn("no se pudo anotar la presencia: {}", e.getMessage());
        }
    }

    private static Long largo(Object v) {
        return v == null ? null : Long.valueOf(v.toString());
    }
}
