package com.erp_maya.authorization.service;

import com.erp_maya.authorization.domain.AuthorizationLevel;
import com.erp_maya.authorization.domain.AuthorizationRequest;
import com.erp_maya.authorization.domain.AuthorizationRule;
import com.erp_maya.authorization.domain.AuthorizationStep;
import com.erp_maya.authorization.domain.AuthorizationType;
import com.erp_maya.authorization.dto.AuthorizationDtos;
import com.erp_maya.authorization.repository.AuthorizationRepositories.*;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.security.service.PasswordEncoder;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El historial de autorizaciones: quién ve qué y con qué datos. */
class AuthorizationHistoryTest {

    private static final Long EMPRESA = 7L;
    private static final Long CAJERO = 1L;
    private static final Long SUPERVISOR = 2L;
    private static final String CLAVE = "clave-de-prueba";
    private static final String HUELLA = new PasswordEncoder().encode(CLAVE);

    /** Qué método del repositorio de solicitudes se llamó y con qué página. */
    private final List<String> consultas = new ArrayList<>();
    private Pageable pagina;
    /** La decisión que se guardó. */
    private AuthorizationStep guardado;
    /** Lo que devuelve el repositorio para la campana. */
    private List<AuthorizationRequest> pendientes = List.of();
    private List<AuthorizationRequest> decididas = List.of();

    @Test
    void quienAutorizaVeLasDeLaEmpresaConSucursalAprobadorYMotivo() {
        Page<AuthorizationDtos.Response> p = servicio().history("rejected", 0, 50, SUPERVISOR);

        assertEquals(List.of("findByCompanyIdAndStatusOrderByResolvedAtDescAndIdDesc"), consultas);
        assertEquals(31, p.getTotalSize());
        AuthorizationDtos.Response r = p.getContent().get(0);
        assertEquals("Luis Cajero", r.requestedByName());
        assertEquals("Zona 10", r.branchName());
        assertEquals("Descuento manual en POS", r.typeName());
        assertEquals("Supervisor", r.levelName());
        assertEquals("Ana Supervisora", r.steps().get(0).approverName());
        assertEquals("Falta el comprobante", r.steps().get(0).comment());
    }

    @Test
    void unaSolicitudSinSucursalNiReglaNoFalla() {
        AuthorizationDtos.Response r = servicio().history("rejected", 0, 50, SUPERVISOR).getContent().get(1);
        assertNull(r.branchName());
        assertNull(r.levelName());
        assertTrue(r.steps().isEmpty());
    }

    @Test
    void quienNoAutorizaSoloVeLasSuyas() {
        servicio().history("approved", 0, 50, CAJERO);
        assertEquals(List.of("findByCompanyIdAndStatusAndRequestedByOrderByResolvedAtDescAndIdDesc"), consultas);
    }

    @Test
    void laPaginaTieneTopeYNoAceptaNegativos() {
        servicio().history("approved", -3, 5000, SUPERVISOR);
        assertEquals(0, pagina.getNumber());
        assertEquals(100, pagina.getSize());
    }

    @Test
    void lasPendientesNoSonHistorial() {
        assertThrows(IllegalStateException.class, () -> servicio().history("pending", 0, 50, SUPERVISOR));
    }

    @Test
    void elMotivoDeQuienAutorizaEnSitioQuedaGuardado() {
        AuthorizationDtos.Response r = servicio().create(enSitio("  Cliente frecuente  "), CAJERO);
        assertEquals("approved", r.status());
        assertEquals("pin", r.resolutionMode());
        assertEquals("Cliente frecuente", guardado.getComment());
        assertEquals(SUPERVISOR, guardado.getApproverId());
    }

    @Test
    void autorizarEnSitioSinMotivoSigueFuncionando() {
        assertEquals("approved", servicio().create(enSitio("   "), CAJERO).status());
        assertNull(guardado.getComment());
        assertEquals("approved", servicio().create(enSitio(null), CAJERO).status());
        assertNull(guardado.getComment());
    }

    @Test
    void laCampanaSoloAvisaDeLasQueEsaPersonaPuedeResolver() {
        AuthorizationRequest suya = solicitud(3L, 6L, 9L);
        suya.setRequestedBy(SUPERVISOR);
        // La 1 sí; la 2 es de otra sucursal; la 3 la pidió la misma persona.
        pendientes = List.of(solicitud(1L, 6L, 9L), solicitud(2L, 6L, 10L), suya);
        assertEquals(List.of(1L), servicio().pendientesPara(SUPERVISOR).stream().map(AuthorizationDtos.Response::id).toList());
        // Sin nivel para autorizar no le avisa nada.
        assertEquals(List.of(), servicio().pendientesPara(CAJERO));
        assertEquals(List.of(), servicio().pendientesPara(null));
    }

    @Test
    void aQuienPidioSoloLeAvisaLoDecididoEnLaBandeja() {
        AuthorizationRequest enSitio = solicitud(2L, 6L, 9L), cancelada = solicitud(3L, 6L, 9L);
        enSitio.setResolutionMode("pin");
        cancelada.setStatus("cancelled");
        decididas = List.of(solicitud(1L, 6L, 9L), enSitio, cancelada);
        assertEquals(List.of(1L), servicio().resueltasPara(CAJERO, java.time.Instant.EPOCH).stream()
                .map(AuthorizationDtos.Response::id).toList());
    }

    private static AuthorizationDtos.CreateRequest enSitio(String motivo) {
        return new AuthorizationDtos.CreateRequest("pos_discount", null, new BigDecimal("85"), null,
                new BigDecimal("17"), "{}", null, "ana@empresa.test", CLAVE, motivo);
    }

    private AuthorizationService servicio() {
        AuthorizationType tipo = new AuthorizationType();
        tipo.setId(5L); tipo.setResolutionMode("both"); tipo.setCode("pos_discount"); tipo.setName("Descuento manual en POS");
        AuthorizationRule regla = new AuthorizationRule();
        regla.setId(6L); regla.setLevelId(8L); regla.setUnit("percent"); regla.setMinValue(BigDecimal.TEN);
        AuthorizationLevel nivel = new AuthorizationLevel();
        nivel.setId(8L); nivel.setName("Supervisor"); nivel.setRank((short) 10);
        Branch sucursal = new Branch();
        sucursal.setId(9L); sucursal.setName("Zona 10");
        User cajero = usuario(CAJERO, "Luis Cajero", null);
        User supervisor = usuario(SUPERVISOR, "Ana Supervisora", 8L);
        supervisor.setStatus("active"); supervisor.setPasswordHash(HUELLA);
        AuthorizationStep paso = new AuthorizationStep();
        paso.setId(1L); paso.setRequestId(100L); paso.setApproverId(SUPERVISOR);
        paso.setDecision("rejected"); paso.setComment("Falta el comprobante");

        Function<Object[], Object> resueltas = args -> {
            pagina = (Pageable) args[args.length - 1];
            return Page.of(List.of(solicitud(100L, 6L, 9L), solicitud(99L, null, null)), pagina, 31L);
        };
        Requests requests = falso(Requests.class, Map.of(
                "findByCompanyIdAndStatusOrderByResolvedAtDescAndIdDesc", resueltas,
                "findByCompanyIdAndStatusAndRequestedByOrderByResolvedAtDescAndIdDesc", resueltas,
                "findByCompanyIdAndStatusOrderByIdDesc", a -> pendientes,
                "findByCompanyIdAndRequestedByAndResolvedAtAfterOrderByResolvedAtDesc", a -> decididas,
                "save", a -> { ((AuthorizationRequest) a[0]).setId(101L); return a[0]; },
                "update", a -> a[0]), consultas);
        List<String> otras = new ArrayList<>();
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(EMPRESA);
        return new AuthorizationService(
                falso(Types.class, Map.of(
                        "findByCompanyIdOrderByNameAsc", a -> List.of(tipo),
                        "findByCompanyIdAndCode", a -> Optional.of(tipo)), otras),
                falso(Rules.class, Map.of(
                        "findByCompanyId", a -> List.of(regla),
                        "findByIdAndCompanyId", a -> Optional.of(regla),
                        "findByCompanyIdAndTypeIdAndActiveTrue", a -> List.of(regla)), otras),
                falso(Levels.class, Map.of(
                        "findByCompanyIdOrderByRankAsc", a -> List.of(nivel),
                        "findByIdAndCompanyId", a -> Optional.of(nivel)), otras),
                requests,
                falso(Steps.class, Map.of(
                        "findByRequestIdInOrderByIdAsc", a -> List.of(paso),
                        "save", a -> guardado = (AuthorizationStep) a[0]), otras),
                falso(UserBranches.class, Map.of(
                        "existsByUserIdAndBranchId", a -> Long.valueOf(9L).equals(a[1])), otras),
                falso(UserRepository.class, Map.of(
                        "findByIdAndCompanyId", a -> Optional.of(CAJERO.equals(a[0]) ? cajero : supervisor),
                        "findByCompanyIdAndEmail", a -> Optional.of(supervisor),
                        "findByCompanyIdAndIdIn", a -> List.of(cajero, supervisor)), otras),
                falso(BranchRepository.class, Map.of("findByCompanyId", a -> List.of(sucursal)), otras),
                new PasswordEncoder(), tenant);
    }

    private static User usuario(Long id, String nombre, Long nivel) {
        User u = new User();
        u.setId(id); u.setCompanyId(EMPRESA); u.setName(nombre); u.setAuthLevelId(nivel);
        return u;
    }

    private static AuthorizationRequest solicitud(Long id, Long regla, Long sucursal) {
        AuthorizationRequest r = new AuthorizationRequest();
        r.setId(id); r.setCompanyId(EMPRESA); r.setTypeId(5L); r.setRuleId(regla); r.setBranchId(sucursal);
        r.setRequestedBy(CAJERO); r.setStatus("rejected"); r.setResolutionMode("tray");
        return r;
    }

    /** Un repositorio que solo responde a los métodos indicados. */
    @SuppressWarnings("unchecked")
    private static <T> T falso(Class<T> tipo, Map<String, Function<Object[], Object>> metodos, List<String> llamadas) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (proxy, metodo, args) -> {
            Function<Object[], Object> f = metodos.get(metodo.getName());
            if (f == null) throw new UnsupportedOperationException(tipo.getSimpleName() + "." + metodo.getName());
            llamadas.add(metodo.getName());
            return f.apply(args);
        });
    }
}
