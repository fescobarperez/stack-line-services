package com.erp_maya.security.controller;

import com.erp_maya.security.permission.PermissionCatalog;
import io.micronaut.http.annotation.Controller;
import io.micronaut.http.annotation.Get;
import io.micronaut.security.annotation.Secured;
import io.micronaut.security.rules.SecurityRule;
import io.micronaut.serde.annotation.Serdeable;

import java.util.List;

/**
 * El catálogo de permisos del ERP: las acciones y las opciones del menú,
 * agrupadas por sección y en orden. Es la única fuente: la matriz de
 * Usuarios y roles (maya-ui) se arma con esto y TINO lo usa para nombrar lo
 * que le falta a un usuario.
 */
@Controller("/api/auth/permission-catalog")
@Secured(SecurityRule.IS_AUTHENTICATED)
public class PermissionCatalogController {

    @Serdeable
    public record Catalog(List<String> actions, List<PermissionCatalog.Section> sections) {}

    private static final Catalog CATALOGO = new Catalog(PermissionCatalog.ACTIONS, PermissionCatalog.SECTIONS);

    @Get
    public Catalog get() {
        return CATALOGO;
    }
}
