package com.erp_maya.platform.service;

import com.erp_maya.common.CredentialCipher;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.fel.domain.CompanyFelSettings;
import com.erp_maya.fel.domain.FelCertifier;
import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.repository.CompanyFelSettingsRepository;
import com.erp_maya.fel.repository.FelCertifierRepository;
import com.erp_maya.fel.repository.FelDocumentRepository;
import com.erp_maya.fel.service.FelSettingsService;
import com.erp_maya.platform.controller.PlatformFelController;
import com.erp_maya.platform.dto.PlatformFelDtos.CertifierIn;
import com.erp_maya.platform.dto.PlatformFelDtos.CompanyFelIn;
import com.erp_maya.platform.dto.PlatformFelDtos.CompanyFelView;
import com.erp_maya.platform.dto.PlatformFelDtos.Issuer;
import com.erp_maya.platform.security.PlatformException;
import com.erp_maya.platform.security.PlatformForbiddenException;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.security.authentication.Authentication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El certificador se registra y se asigna en la consola; el ERP lo usa para
 * consultar NIT. Se prueba de punta a punta: lo que guarda la consola es lo que
 * FelSettingsService le entrega al cliente del certificador.
 */
class PlatformFelServiceTest {

    private static final String PRUEBAS = "https://pruebas.digifact.test/api";
    private static final String PRODUCCION = "https://digifact.test/api";

    private final List<FelCertifier> certificadores = new ArrayList<>();
    private final Map<Long, CompanyFelSettings> asignaciones = new HashMap<>();
    private final Map<Long, Company> empresas = new HashMap<>();
    private final Set<Long> conFel = Set.of(1L, 3L);
    private long porSalir;
    private FelSettingsService ajustes;
    private PlatformFelService servicio;

    @BeforeEach
    void preparar() {
        certificadores.add(certificador("digifact", "Digifact"));
        empresa(1L, "Zapatería", "active", "4465394-8");
        empresa(2L, "Abarrotería", "active", null);
        empresa(3L, "Cerrada", "cancelled", "576937K");
        servicio = servicio(new CredentialCipher("clave-de-prueba-de-mas-de-32-caracteres"));
    }

    // ── Certificar de verdad ──

    @Test
    void paraCertificarTieneQueEstarTodo() {
        assertEquals("simulado", ajustes.modo(1L));
        PlatformException e = assertThrows(PlatformException.class, () -> servicio.save(1L,
                new CompanyFelIn(1L, "pruebas", null, null, true, new Issuer(null, null, null, null, null, null, null, null, null, null)), "Ana"));
        assertEquals(Set.of("username", "password", "issuer.name", "issuer.isrPhrase", "issuer.establishmentCode", "issuer.establishmentName",
                "issuer.address", "issuer.postalCode", "issuer.municipality", "issuer.department"), e.getFields().keySet());

        CompanyFelView v = servicio.save(1L, new CompanyFelIn(1L, "pruebas", "USER_TEST", "clave", true, emisor()), "Ana");
        assertTrue(v.certify());
        assertEquals("Zapatería, S. A.", v.issuer().name());
        assertEquals("pruebas", ajustes.modo(1L));
        assertEquals("Sujeto a retención definitiva ISR", ajustes.get().phrases());
        assertEquals("2 · Tienda", ajustes.get().establishment());

        // La consola anterior no manda nada de esto: no lo borra ni la apaga.
        assertTrue(servicio.save(1L, digifact("pruebas", "USER_TEST", null), "Ana").certify());
        assertEquals("Guatemala", servicio.get(1L).issuer().department());

        assertFalse(servicio.save(1L, new CompanyFelIn(1L, "pruebas", "USER_TEST", null, false, null), "Ana").certify());
        assertEquals("simulado", ajustes.modo(1L));
    }

    @Test
    void losDatosDelEmisorSeRevisanPorCampo() {
        Issuer malo = new Issuer("x".repeat(101), 3, false, 0, "y".repeat(101), "z".repeat(101), "123", "m".repeat(51), "d".repeat(51), new BigDecimal("-1"));
        assertEquals(Set.of("issuer.name", "issuer.isrPhrase", "issuer.establishmentCode", "issuer.establishmentName", "issuer.address",
                        "issuer.postalCode", "issuer.municipality", "issuer.department", "issuer.finalConsumerMax"),
                assertThrows(PlatformException.class, () -> servicio.save(1L, new CompanyFelIn(1L, "pruebas", "U", "c", null, malo), "Ana"))
                        .getFields().keySet());
    }

    @Test
    void enProduccionLaCuentaEsDelNitDeLaEmpresa() {
        PlatformException e = assertThrows(PlatformException.class, () -> servicio.save(1L,
                new CompanyFelIn(1L, "produccion", "GT.000005888492.USUARIO", "clave", true, emisor()), "Ana"));
        assertTrue(e.getFields().get("username").contains("5888492"));
        assertTrue(servicio.save(1L, new CompanyFelIn(1L, "produccion", "USUARIO", "clave", true, emisor()), "Ana").certify());
    }

    @Test
    void conFacturasPorSalirNoSeCambiaDeCuenta() {
        servicio.save(1L, new CompanyFelIn(1L, "pruebas", "USER_TEST", "clave", true, emisor()), "Ana");
        porSalir = 2;
        assertEquals("FEL_PENDING", assertThrows(PlatformException.class,
                () -> servicio.save(1L, digifact("produccion", "USUARIO", "clave"), "Ana")).getCode());
        asignaciones.get(1L).setEnvironment("pruebas");
        // Corregir la misma cuenta sí: puede ser justo lo que las tiene detenidas.
        servicio.save(1L, digifact("pruebas", "USER_TEST", "nueva"), "Ana");
    }

    private static Issuer emisor() {
        return new Issuer(" Zapatería, S. A. ", 2, false, 2, "Tienda", "CIUDAD", "01010", "Guatemala", "Guatemala", null);
    }

    // ── Registro ──

    @Test
    void soloSeRegistranLosQueElSistemaSabeLlamarYUnaVez() {
        PlatformException e = assertThrows(PlatformException.class, () -> servicio.create(alta("infile", PRUEBAS), "Ana"));
        assertTrue(e.getFields().get("code").contains("sepa llamar"));
        assertEquals("CERTIFIER_TAKEN", assertThrows(PlatformException.class,
                () -> servicio.create(alta("digifact", PRUEBAS), "Ana")).getCode());

        certificadores.clear();
        assertEquals("digifact", servicio.create(alta("digifact", PRUEBAS), "Ana").code());
        assertEquals("Ana", certificadores.get(0).getUpdatedBy());
        assertEquals(List.of("digifact"), servicio.catalog().certifierCodes());
    }

    @Test
    void lasCredencialesSoloViajanPorHttps() {
        for (String mala : new String[] {"", "http://digifact.test/api", "ftp://digifact.test", "digifact.test/api",
                "https://", "https://digifact.test/api?x=1", "https://ana:clave@digifact.test/api", "https://con espacio.test"}) {
            assertFalse(PlatformFelService.urlValida(mala), mala);
        }
        for (String buena : new String[] {PRODUCCION, "https://digifact.test/api/", "http://localhost:9090/api", "http://127.0.0.1:9090"}) {
            assertTrue(PlatformFelService.urlValida(buena), buena);
        }
        PlatformException e = assertThrows(PlatformException.class,
                () -> servicio.update(1L, new CertifierIn(null, " ", "http://digifact.test", null, null), "Ana"));
        assertEquals(Set.of("name", "testUrl"), e.getFields().keySet());
    }

    @Test
    void unCertificadorEnUsoNoSeDesactiva() {
        servicio.save(1L, digifact("pruebas", "USER_TEST", "clave"), "Ana");
        CertifierIn apagar = new CertifierIn(null, null, null, null, false);
        PlatformException e = assertThrows(PlatformException.class, () -> servicio.update(1L, apagar, "Ana"));
        assertEquals("CERTIFIER_IN_USE", e.getCode());
        assertEquals("Lo usa una empresa: hay que quitárselo antes de desactivarlo", e.getMessage());

        // Cambiarle el nombre sí se puede, y no toca lo demás.
        assertEquals("Digifact GT", servicio.update(1L, new CertifierIn(null, " Digifact GT ", null, null, null), "Ana").name());
        assertEquals(PRUEBAS, certificadores.get(0).getTestUrl());

        servicio.save(1L, new CompanyFelIn(null, null, null, null, null, null), "Ana");
        assertFalse(servicio.update(1L, apagar, "Ana").active());
        assertTrue(assertThrows(PlatformException.class, () -> servicio.save(1L, digifact("pruebas", "U", "c"), "Ana"))
                .getFields().containsKey("certifierId"), "uno inactivo no se asigna");
    }

    // ── Asignación ──

    @Test
    void loQueGuardaLaConsolaEsLoQueUsaLaConsultaDeNit() {
        CompanyFelView v = servicio.save(1L, digifact("pruebas", " USER_TEST ", "clave-secreta"), "Ana");
        assertEquals("Digifact", v.certifier().name());
        assertEquals("USER_TEST", v.username());
        assertTrue(v.hasPassword());
        assertEquals("44653948", v.issuerNit());
        assertTrue(v.issuerNitValid());
        assertEquals("Ana", v.updatedBy());
        assertFalse(v.toString().contains("clave-secreta"));
        assertFalse(asignaciones.get(1L).getPasswordEnc().contains("clave-secreta"));

        FelSettingsService.Credenciales c = ajustes.credenciales(1L).orElseThrow();
        assertEquals(new FelSettingsService.Credenciales("Digifact", "pruebas", PRUEBAS, "USER_TEST", "clave-secreta", "44653948"), c);

        servicio.save(1L, digifact("produccion", "USER_PROD", "otra-clave"), "Ana");
        c = ajustes.credenciales(1L).orElseThrow();
        assertEquals(PRODUCCION, c.url());
        assertEquals("otra-clave", c.clave());
    }

    @Test
    void laContrasenaEnBlancoConservaLaGuardadaSoloEnLaMismaCuenta() {
        servicio.save(1L, digifact("pruebas", "USER_TEST", "clave-secreta"), "Ana");
        servicio.save(1L, digifact("pruebas", "USER_TEST2", "  "), "Ana");
        assertEquals("clave-secreta", ajustes.credenciales(1L).orElseThrow().clave());

        PlatformException e = assertThrows(PlatformException.class,
                () -> servicio.save(1L, digifact("produccion", "USER_PROD", null), "Ana"));
        assertEquals(Set.of("password"), e.getFields().keySet());
        // No se guardó a medias: sigue funcionando como estaba.
        assertEquals("pruebas", ajustes.credenciales(1L).orElseThrow().ambiente());
    }

    @Test
    void sePuedeAsignarYCompletarLasCredencialesDespues() {
        CompanyFelView v = servicio.save(1L, digifact("produccion", null, null), "Ana");
        assertEquals("produccion", v.environment());
        assertFalse(v.hasPassword());
        assertTrue(ajustes.credenciales(1L).isEmpty(), "sin credenciales no se llama al certificador");

        servicio.save(1L, digifact("produccion", "USER_PROD", "clave"), "Ana");
        assertTrue(ajustes.credenciales(1L).isPresent());
    }

    @Test
    void quitarloBorraSusCredenciales() {
        servicio.save(1L, digifact("produccion", "USER_PROD", "clave"), "Ana");
        CompanyFelView v = servicio.save(1L, new CompanyFelIn(null, "produccion", "USER_PROD", "clave", null, null), "Luis");
        assertNull(v.certifier());
        assertNull(v.username());
        assertFalse(v.hasPassword());
        assertEquals("Luis", v.updatedBy());
        assertNull(asignaciones.get(1L).getPasswordEnc());
        assertNull(asignaciones.get(1L).getUsername());
        assertTrue(ajustes.credenciales(1L).isEmpty());

        // Quitárselo a quien no tiene no deja rastro.
        servicio.save(2L, new CompanyFelIn(null, null, null, null, null, null), "Luis");
        assertFalse(asignaciones.containsKey(2L));
    }

    @Test
    void unaContrasenaViejaSinCertificadorNoRevive() {
        // La pantalla anterior dejaba usuario y contraseña guardados al pasar a «simulado».
        CompanyFelSettings vieja = new CompanyFelSettings();
        vieja.setCompanyId(1L);
        vieja.setUsername("VIEJO");
        vieja.setPasswordEnc("v1:algo");
        asignaciones.put(1L, vieja);
        assertFalse(servicio.get(1L).hasPassword());
        assertNull(servicio.get(1L).username());

        servicio.save(1L, digifact("pruebas", "USER_TEST", null), "Ana");
        assertNull(asignaciones.get(1L).getPasswordEnc());
    }

    @Test
    void losDatosMalosSeDicenPorCampo() {
        PlatformException e = assertThrows(PlatformException.class, () -> servicio.save(1L,
                new CompanyFelIn(99L, "sandbox", "u".repeat(121), "c".repeat(121), null, null), "Ana"));
        assertEquals(Set.of("certifierId", "environment", "username", "password"), e.getFields().keySet());
        assertTrue(asignaciones.isEmpty());
        assertEquals("NOT_FOUND", assertThrows(PlatformException.class, () -> servicio.get(99L)).getCode());
    }

    @Test
    void sinClaveDelServidorNoSeGuardaLaContrasena() {
        servicio = servicio(new CredentialCipher(""));
        assertFalse(servicio.catalog().credentialsKeyReady());
        assertEquals("CREDENTIALS_KEY_MISSING", assertThrows(PlatformException.class,
                () -> servicio.save(1L, digifact("pruebas", "USER_TEST", "clave"), "Ana")).getCode());
        assertTrue(asignaciones.isEmpty());
        // Asignarlo sin contraseña sí se puede.
        assertEquals("USER_TEST", servicio.save(1L, digifact("pruebas", "USER_TEST", null), "Ana").username());
    }

    @Test
    void listaLasEmpresasQueFacturanOTienenCertificador() {
        assertEquals(List.of("Zapatería"), nombres(), "sin FEL en su plan ni canceladas");
        servicio.save(2L, digifact("pruebas", null, null), "Ana");
        assertEquals(List.of("Abarrotería", "Zapatería"), nombres());
        assertFalse(servicio.get(2L).moduleEnabled());
        assertNull(servicio.get(2L).issuerNit());
        assertFalse(servicio.get(2L).issuerNitValid());
        empresas.get(2L).setNit("4465394-1");
        assertEquals("44653941", servicio.get(2L).issuerNit());
        assertFalse(servicio.get(2L).issuerNitValid(), "el dígito verificador no cuadra");
    }

    @Test
    void unaCuentaConSuPropioNitNoDependeDelDeLaEmpresa() {
        empresas.get(2L).setNit("4465394-1");
        CompanyFelView v = servicio.save(2L, digifact("pruebas", "GT.000005888492.USER_TEST", "clave"), "Ana");
        assertEquals("5888492", v.issuerNit());
        assertTrue(v.issuerNitValid());
        assertEquals("5888492", ajustes.credenciales(2L).orElseThrow().nitEmisor());
    }

    // ── Lo que ve la empresa y quién puede ──

    @Test
    void laEmpresaVeCualTienePeroNoSusCredenciales() {
        assertEquals(new FelSettingsDtos.Response("simulado", null, null, "simulado", null, null, null, null), ajustes.get());
        servicio.save(1L, digifact("pruebas", "USER_TEST", "clave"), "Ana");
        assertEquals(new FelSettingsDtos.Response("digifact", "Digifact", "pruebas", "simulado", null, null, null, null), ajustes.get());
        assertFalse(ajustes.get().toString().contains("USER_TEST"));
    }

    @Test
    void soloElDuenoCambiaYSoporteSoloPrueba() {
        PlatformFelController api = new PlatformFelController(servicio, null);
        for (String rol : new String[] {"support", "viewer"}) {
            assertThrows(PlatformForbiddenException.class, () -> api.create(alta("digifact", PRUEBAS), operador(rol)));
            assertThrows(PlatformForbiddenException.class, () -> api.update(1L, alta(null, PRUEBAS), operador(rol)));
            assertThrows(PlatformForbiddenException.class, () -> api.save(1L, digifact("pruebas", "U", "c"), operador(rol)));
        }
        assertThrows(PlatformForbiddenException.class, () -> api.test(1L, operador("viewer")));
        assertEquals("Fernando", api.save(1L, digifact("pruebas", "U", "c"), operador("owner")).updatedBy());
    }

    // ── Dobles ──

    private List<String> nombres() {
        return servicio.companies().stream().map(CompanyFelView::companyName).toList();
    }

    private static CompanyFelIn digifact(String ambiente, String usuario, String clave) {
        return new CompanyFelIn(1L, ambiente, usuario, clave, null, null);
    }

    private static CertifierIn alta(String code, String url) {
        return new CertifierIn(code, "Certificador", url, PRODUCCION, null);
    }

    private static Authentication operador(String rol) {
        return Authentication.build("1", Map.of("role", rol, "name", "Fernando"));
    }

    private static FelCertifier certificador(String code, String nombre) {
        FelCertifier c = new FelCertifier();
        c.setId(1L);
        c.setCode(code);
        c.setName(nombre);
        c.setTestUrl(PRUEBAS);
        c.setProdUrl(PRODUCCION);
        return c;
    }

    private void empresa(Long id, String nombre, String estado, String nit) {
        Company e = new Company();
        e.setId(id);
        e.setName(nombre);
        e.setCode("E" + id);
        e.setStatus(estado);
        e.setNit(nit);
        empresas.put(id, e);
    }

    private PlatformFelService servicio(CredentialCipher cifrado) {
        FelCertifierRepository repoCert = doble(FelCertifierRepository.class, Map.of(
                "findAll", a -> List.copyOf(certificadores),
                "findById", a -> certificadores.stream().filter(c -> c.getId().equals(a[0])).findFirst(),
                "findByCode", a -> certificadores.stream().filter(c -> c.getCode().equals(a[0])).findFirst(),
                "save", a -> { ((FelCertifier) a[0]).setId(1L); certificadores.add((FelCertifier) a[0]); return a[0]; },
                "update", a -> a[0]));
        CompanyFelSettingsRepository repoAsig = doble(CompanyFelSettingsRepository.class, Map.of(
                "findById", a -> Optional.ofNullable(asignaciones.get((Long) a[0])),
                "countInUse", a -> asignaciones.values().stream().filter(x -> x.getProvider().equals(a[0])).count(),
                "save", a -> { asignaciones.put(((CompanyFelSettings) a[0]).getCompanyId(), (CompanyFelSettings) a[0]); return a[0]; },
                "update", a -> a[0],
                "flush", a -> null));
        CompanyRepository repoEmp = doble(CompanyRepository.class, Map.of(
                "findAll", a -> List.copyOf(empresas.values()),
                "findById", a -> Optional.ofNullable(empresas.get((Long) a[0]))));
        CompanySettingRepository repoAjustes = doble(CompanySettingRepository.class, Map.of(
                "findByCompanyIdAndSettingKey", a -> Optional.empty()));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(1L);
        ajustes = new FelSettingsService(repoAsig, repoCert, repoAjustes, repoEmp, cifrado, tenant);
        SubscriptionService planes = new SubscriptionService(null, null, null, null, null) {
            @Override
            public List<String> modules(Long companyId) {
                return conFel.contains(companyId) ? List.of("base", "fel") : List.of("base");
            }
        };
        FelDocumentRepository repoDte = doble(FelDocumentRepository.class, Map.of("countByCompanyIdAndStatusIn", a -> porSalir));
        return new PlatformFelService(repoCert, repoAsig, repoEmp, planes, ajustes, cifrado, repoDte);
    }

    @SuppressWarnings("unchecked")
    private static <T> T doble(Class<T> tipo, Map<String, Function<Object[], Object>> metodos) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[] {tipo}, (p, m, args) -> {
            Function<Object[], Object> f = metodos.get(m.getName());
            if (f == null) throw new UnsupportedOperationException(tipo.getSimpleName() + "." + m.getName());
            return f.apply(args);
        });
    }
}
