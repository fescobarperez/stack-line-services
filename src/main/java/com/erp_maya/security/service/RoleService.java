package com.erp_maya.security.service;

import com.erp_maya.security.domain.Role;
import com.erp_maya.security.dto.RoleDtos;
import com.erp_maya.security.repository.RoleRepository;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Set;

@Singleton
public class RoleService {

    private final RoleRepository repository;
    private final UserRepository users;
    private final TenantContext tenant;

    public RoleService(RoleRepository repository, UserRepository users, TenantContext tenant) {
        this.repository = repository;
        this.users = users;
        this.tenant = tenant;
    }

    @Transactional
    public List<RoleDtos.Response> list() {
        Set<Long> delAsistente = Set.copyOf(users.systemRoleIds(tenant.getCompanyId()));
        return repository.findByCompanyId(tenant.getCompanyId())
                .stream().map(r -> toResponse(r, delAsistente)).toList();
    }

    @Transactional
    public RoleDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public RoleDtos.Response create(RoleDtos.Request req) {
        Role r = new Role();
        r.setCompanyId(tenant.getCompanyId());
        apply(r, req);
        return toResponse(repository.save(r));
    }

    @Transactional
    public RoleDtos.Response update(Long id, RoleDtos.Request req) {
        Role r = find(id);
        apply(r, req);
        return toResponse(repository.update(r));
    }

    /** Un rol en uso no se borra: el usuario quedaría sin rol (y la base lo rechaza). */
    @Transactional
    public void delete(Long id) {
        Role r = find(id);
        if (users.countSystemByRole(r.getId()) > 0) {
            throw new IllegalStateException("Este es el rol de TINO con tus clientes: no se puede borrar. "
                    + "Quítale permisos si quieres limitar lo que hace.");
        }
        long personas = users.countPeopleByRole(r.getId());
        if (personas > 0) {
            throw new IllegalStateException(personas == 1
                    ? "Un usuario tiene este rol. Asígnale otro antes de borrarlo."
                    : personas + " usuarios tienen este rol. Asígnales otro antes de borrarlo.");
        }
        repository.delete(r);
    }

    private void apply(Role r, RoleDtos.Request req) {
        r.setName(req.name());
        r.setDescription(req.description());
        r.setPermissions(req.permissions() != null ? req.permissions() : List.of());
    }

    private Role find(Long id) {
        return repository.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Rol " + id + " no encontrado"));
    }

    private RoleDtos.Response toResponse(Role r) {
        return toResponse(r, Set.copyOf(users.systemRoleIds(r.getCompanyId())));
    }

    private static RoleDtos.Response toResponse(Role r, Set<Long> delAsistente) {
        return new RoleDtos.Response(r.getId(), r.getName(), r.getDescription(), r.getPermissions(),
                delAsistente.contains(r.getId()));
    }
}
