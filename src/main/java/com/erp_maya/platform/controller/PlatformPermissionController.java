package com.erp_maya.platform.controller;

import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.platform.domain.PlatformOperator;
import com.erp_maya.platform.security.PlatformAccess;
import com.erp_maya.platform.security.PlatformException;
import com.erp_maya.security.permission.PermissionDenialStore;
import com.erp_maya.security.permission.PermissionMode;
import com.erp_maya.security.permission.PermissionModeService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.PathVariable;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.QueryValue;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;
import java.util.Map;

/**
 * Permisos del rol en la API, por empresa: en qué modo están (audit o
 * enforce) y qué se negó o se habría negado. Leer: cualquier operador.
 * Cambiar el modo: owner.
 */
@Controller("/api/platform/companies/{id}")
@Secured(SecurityRule.IS_AUTHENTICATED)
@ExecuteOn(TaskExecutors.BLOCKING)
public class PlatformPermissionController {

    /** {@code mode}: el propio de la empresa (null = usa el del servidor). */
    @Serdeable
    public record ModeView(@Nullable String mode, String defaultMode, String effectiveMode) {}

    @Serdeable
    public record ModeIn(@Nullable String mode) {}

    private final CompanyRepository companies;
    private final PermissionModeService modes;
    private final PermissionDenialStore denials;

    public PlatformPermissionController(CompanyRepository companies, PermissionModeService modes,
                                        PermissionDenialStore denials) {
        this.companies = companies;
        this.modes = modes;
        this.denials = denials;
    }

    @Get("/permissions")
    public ModeView mode(@PathVariable Long id) {
        existe(id);
        return view(id);
    }

    @Put("/permissions")
    public ModeView saveMode(@PathVariable Long id, @Body ModeIn in, Authentication auth) {
        PlatformAccess.require(auth, PlatformOperator.OWNER);
        existe(id);
        PermissionMode m;
        try {
            m = PermissionMode.parse(in.mode());
        } catch (IllegalArgumentException e) {
            throw PlatformException.validation(Map.of("mode", "Usa audit, enforce o vacío"));
        }
        Object name = auth.getAttributes().get("name");
        modes.setOverride(id, m, name == null ? "Operador" : name.toString());
        return view(id);
    }

    /** Lo negado (enforce) o lo que se habría negado (audit) en los últimos días; 7 por defecto, 90 como mucho. */
    @Get("/permission-denials{?days}")
    public List<PermissionDenialStore.Summary> denials(@PathVariable Long id, @Nullable @QueryValue Integer days) {
        existe(id);
        int d = days == null ? 7 : Math.min(Math.max(days, 1), 90);
        return denials.summary(id, d);
    }

    private ModeView view(Long id) {
        PermissionMode propio = modes.override(id);
        return new ModeView(propio == null ? null : propio.code(), modes.defaultMode().code(), modes.mode(id).code());
    }

    private void existe(Long id) {
        if (!companies.existsById(id)) throw PlatformException.notFound("La empresa no existe");
    }
}
