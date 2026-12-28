package com.erp_maya.tour.controller;

import com.erp_maya.common.TenantContext;
import com.erp_maya.tour.dto.UserTourDtos;
import com.erp_maya.tour.service.UserTourService;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.annotation.Body;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.http.annotation.Put;
import io.micronaut.http.annotation.Status;
import io.micronaut.scheduling.TaskExecutors;
import io.micronaut.scheduling.annotation.ExecuteOn;
import io.micronaut.security.authentication.Authentication;
import jakarta.validation.Valid;

import java.util.List;

/** Los recorridos guiados de quien pregunta. El usuario sale de su sesión, nunca de la petición. */
@Controller("/api/me/tours")
@ExecuteOn(TaskExecutors.BLOCKING)
public class UserTourController {

    private final UserTourService service;
    private final TenantContext tenant;

    public UserTourController(UserTourService service, TenantContext tenant) {
        this.service = service;
        this.tenant = tenant;
    }

    @Get
    public UserTourDtos.Status status(@Nullable Authentication auth) {
        Long userId = usuario(auth);
        return userId == null ? new UserTourDtos.Status(false, List.of()) : service.status(tenant.getCompanyId(), userId);
    }

    @Put("/{tour}")
    @Status(HttpStatus.NO_CONTENT)
    public void save(String tour, @Valid @Body UserTourDtos.Request request, @Nullable Authentication auth) {
        Long userId = usuario(auth);
        if (userId == null) throw new IllegalStateException("Esta sesión no es de un usuario.");
        service.save(tenant.getCompanyId(), userId, tour, request);
    }

    /** Nulo en las sesiones que no son de una persona (la credencial de TINO). */
    static @Nullable Long usuario(@Nullable Authentication auth) {
        Object id = auth == null ? null : auth.getAttributes().get("userId");
        return id == null ? null : Long.valueOf(id.toString());
    }
}
