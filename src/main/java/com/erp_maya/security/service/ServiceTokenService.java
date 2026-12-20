package com.erp_maya.security.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.security.domain.Role;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.dto.ServiceTokenDtos;
import com.erp_maya.security.repository.RoleRepository;
import com.erp_maya.security.repository.UserRepository;
import io.micronaut.context.annotation.Value;
import io.micronaut.security.authentication.Authentication;
import io.micronaut.security.token.generator.TokenGenerator;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Emite el token con el que agents-services opera el ERP en nombre de una empresa.
 *
 * <p>Reemplaza al usuario bot global: cada empresa tiene su propio usuario de
 * sistema «Asistente» (estado {@code system}, sin contraseña, no puede iniciar
 * sesión ni aparece en la lista de usuarios). El token lleva el {@code companyId}
 * de esa empresa, así el {@code TenantFilter} aísla los datos igual que con un
 * usuario normal, y {@code kind=service} para distinguirlo en la bitácora.
 *
 * <p>Lo que puede hacer sale del rol de ese usuario, que la empresa edita en
 * Usuarios y roles como cualquier otro. La primera vez se crea el rol
 * «Asistente TINO» con {@link #PERMISOS_INICIALES}. Como el resto de tokens, un
 * cambio en el rol se nota cuando se renueva el token; por eso dura poco
 * ({@code erp.security.service-token-expiration}, 5 minutos): quien edita el rol
 * ve el efecto en minutos y no en una hora.
 */
@Singleton
public class ServiceTokenService {

    public static final String STATUS_SYSTEM = "system";
    static final String NOMBRE_ASISTENTE = "Asistente";
    static final String NOMBRE_ROL = "Asistente TINO";
    static final String DESCRIPCION_ROL =
            "Lo que TINO puede hacer cuando atiende a clientes por WhatsApp o la página web, sin un usuario del ERP.";
    static final Set<String> ESTADOS_HABILITADOS = Set.of("active", "trial");

    /**
     * Con lo que nace el rol del asistente: lo que ya hacía con clientes antes
     * de tener rol. Cotizar (ver, crear, enviar y registrar la decisión del
     * cliente), buscar y registrar clientes y prospectos, y en Salud buscar y
     * registrar pacientes y agendar, reprogramar, confirmar o cancelar citas.
     * Nunca el expediente clínico ni la configuración de la agenda. Después lo
     * decide la empresa.
     */
    static final List<String> PERMISOS_INICIALES = List.of(
            "clients|ver", "clients|crear",
            "quotes|ver", "quotes|crear", "quotes|editar",
            "patients|ver", "patients|crear",
            "agenda|ver", "agenda|crear", "agenda|editar");

    private final CompanyRepository companies;
    private final UserRepository users;
    private final RoleRepository roles;
    private final TokenGenerator tokenGenerator;
    private final String serviceKey;
    private final int expiration;

    public ServiceTokenService(CompanyRepository companies,
                               UserRepository users,
                               RoleRepository roles,
                               TokenGenerator tokenGenerator,
                               @Value("${erp.agent.api-key:}") String serviceKey,
                               @Value("${erp.security.service-token-expiration:300}") int expiration) {
        this.companies = companies;
        this.users = users;
        this.roles = roles;
        this.tokenGenerator = tokenGenerator;
        this.serviceKey = serviceKey;
        this.expiration = expiration;
    }

    /** La llave de servicio recibida coincide con la configurada (comparación en tiempo constante). */
    public boolean llaveValida(String recibida) {
        return llaveValida(serviceKey, recibida);
    }

    static boolean llaveValida(String esperada, String recibida) {
        if (esperada == null || esperada.isBlank() || recibida == null) {
            return false;
        }
        return MessageDigest.isEqual(esperada.getBytes(StandardCharsets.UTF_8),
                recibida.getBytes(StandardCharsets.UTF_8));
    }

    static boolean empresaHabilitada(String status) {
        return status != null && ESTADOS_HABILITADOS.contains(status);
    }

    @Transactional
    public ServiceTokenDtos.Response emitir(Long companyId) {
        Company company = companies.findById(companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Empresa " + companyId + " no encontrada"));
        if (!empresaHabilitada(company.getStatus())) {
            throw new EmpresaNoHabilitadaException(companyId, company.getStatus());
        }
        User asistente = users.findFirstByCompanyIdAndStatus(companyId, STATUS_SYSTEM)
                .orElseGet(() -> crearAsistente(companyId));
        Role rol = rolDe(asistente);

        Map<String, Object> attributes = new HashMap<>();
        attributes.put("userId", asistente.getId());
        attributes.put("companyId", company.getId());
        attributes.put("companyName", company.getName());
        attributes.put("name", asistente.getName());
        attributes.put("kind", "service");
        attributes.put("roleId", rol.getId());
        attributes.put("roleName", rol.getName());
        attributes.put("permissions", rol.getPermissions() == null ? List.of() : List.copyOf(rol.getPermissions()));

        Authentication authentication = Authentication.build(
                String.valueOf(asistente.getId()), List.of(), attributes);
        String token = tokenGenerator.generateToken(authentication, expiration)
                .orElseThrow(() -> new IllegalStateException("No se pudo generar el token de servicio."));
        return new ServiceTokenDtos.Response(token, expiration);
    }

    private User crearAsistente(Long companyId) {
        User u = new User();
        u.setCompanyId(companyId);
        u.setName(NOMBRE_ASISTENTE);
        u.setStatus(STATUS_SYSTEM);
        return users.save(u);
    }

    /**
     * El rol del asistente; si aún no tiene, se le asigna «Asistente TINO»
     * (el que ya exista con ese nombre o uno nuevo con los permisos iniciales).
     */
    private Role rolDe(User asistente) {
        if (asistente.getRole() != null) {
            return asistente.getRole();
        }
        Long companyId = asistente.getCompanyId();
        Role rol = roles.findByCompanyIdAndName(companyId, NOMBRE_ROL).orElseGet(() -> {
            Role r = new Role();
            r.setCompanyId(companyId);
            r.setName(NOMBRE_ROL);
            r.setDescription(DESCRIPCION_ROL);
            r.setPermissions(new ArrayList<>(PERMISOS_INICIALES));
            return roles.save(r);
        });
        asistente.setRole(rol);
        users.update(asistente);
        return rol;
    }

    /** La empresa existe pero está suspendida o cancelada: el asistente no opera. */
    public static class EmpresaNoHabilitadaException extends RuntimeException {
        public EmpresaNoHabilitadaException(Long companyId, String status) {
            super("La empresa " + companyId + " no está habilitada (" + status + ").");
        }
    }
}
