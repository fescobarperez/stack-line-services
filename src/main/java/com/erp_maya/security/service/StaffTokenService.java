package com.erp_maya.security.service;

import com.erp_maya.authorization.domain.AuthorizationLevel;
import com.erp_maya.authorization.repository.AuthorizationRepositories;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.security.domain.Role;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.dto.ServiceTokenDtos;
import com.erp_maya.security.repository.UserRepository;
import io.micronaut.context.annotation.Value;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.token.generator.TokenGenerator;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Personal por WhatsApp (fase 4b de insumos): cuando alguien escribe al
 * WhatsApp de la empresa, agents-services pregunta si ese número es de un
 * usuario y, si lo es, recibe un token corto DE ESE USUARIO. Así TINO lo
 * atiende con sus permisos —igual que en el widget del ERP— y no con los del
 * asistente: lo que el usuario no puede ver en el ERP, TINO tampoco.
 *
 * Solo para usuarios activos que aceptaron que TINO los atienda por WhatsApp
 * (`users.whatsapp_staff`) y cuyo teléfono no se repite en la empresa. Se
 * pide con la llave de servicio, por /api/internal, que no sale a internet.
 */
@Singleton
public class StaffTokenService {

    static final String KIND = "whatsapp_staff";

    private final CompanyRepository companies;
    private final UserRepository users;
    private final AuthorizationRepositories.Levels levels;
    private final TokenGenerator tokenGenerator;
    private final int expiration;

    public StaffTokenService(CompanyRepository companies, UserRepository users,
                             AuthorizationRepositories.Levels levels, TokenGenerator tokenGenerator,
                             @Value("${erp.security.staff-token-expiration:900}") int expiration) {
        this.companies = companies;
        this.users = users;
        this.levels = levels;
        this.tokenGenerator = tokenGenerator;
        this.expiration = expiration;
    }

    /** El token del usuario de ese teléfono, o vacío si no es personal reconocible. */
    @Transactional
    public Optional<ServiceTokenDtos.StaffResponse> emitir(Long companyId, String phone) {
        Company company = companies.findById(companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Empresa " + companyId + " no encontrada"));
        if (!ServiceTokenService.empresaHabilitada(company.getStatus())) {
            throw new ServiceTokenService.EmpresaNoHabilitadaException(companyId, company.getStatus());
        }
        String ultimos = WhatsAppStaffRules.ultimos(phone);
        if (ultimos == null) return Optional.empty();
        List<User> encontrados = users.findByCompanyIdAndPhoneDigits(companyId, ultimos, WhatsAppStaffRules.DIGITOS);
        if (encontrados.size() != 1) return Optional.empty();
        User u = encontrados.get(0);
        if (!"active".equals(u.getStatus()) || !u.isWhatsappStaff()) return Optional.empty();

        Role role = u.getRole();
        List<String> permisos = role != null && role.getPermissions() != null ? role.getPermissions() : List.of();
        AuthorizationLevel level = u.getAuthLevelId() == null ? null
                : levels.findByIdAndCompanyId(u.getAuthLevelId(), companyId).orElse(null);

        // Los mismos datos que el token de inicio de sesión, más `kind` para la bitácora.
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("userId", u.getId());
        attributes.put("companyId", company.getId());
        attributes.put("companyName", company.getName());
        attributes.put("email", u.getEmail());
        attributes.put("name", u.getName());
        attributes.put("roleId", role != null ? role.getId() : null);
        attributes.put("roleName", role != null ? role.getName() : null);
        attributes.put("authLevelId", level != null ? level.getId() : null);
        attributes.put("authLevelRank", level != null ? level.getRank() : null);
        attributes.put("permissions", permisos);
        attributes.put("kind", KIND);

        String token = tokenGenerator.generateToken(Authentication.build(String.valueOf(u.getId()), permisos, attributes), expiration)
                .orElseThrow(() -> new IllegalStateException("No se pudo generar el token del usuario."));
        return Optional.of(new ServiceTokenDtos.StaffResponse(token, expiration, u.getId(), u.getName(),
                role != null ? role.getName() : null));
    }
}
