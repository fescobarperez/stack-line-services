package com.erp_maya.platform.service;

import com.erp_maya.common.CredentialCipher;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.fel.domain.CompanyFelSettings;
import com.erp_maya.fel.domain.FelCertifier;
import com.erp_maya.fel.repository.CompanyFelSettingsRepository;
import com.erp_maya.fel.repository.FelCertifierRepository;
import com.erp_maya.fel.repository.FelDocumentRepository;
import com.erp_maya.fel.service.FelSettingsService;
import com.erp_maya.fel.service.FelStatus;
import com.erp_maya.fel.service.NitGuatemala;
import com.erp_maya.platform.dto.PlatformFelDtos.CatalogView;
import com.erp_maya.platform.dto.PlatformFelDtos.CertifierIn;
import com.erp_maya.platform.dto.PlatformFelDtos.CertifierRef;
import com.erp_maya.platform.dto.PlatformFelDtos.CertifierView;
import com.erp_maya.platform.dto.PlatformFelDtos.CompanyFelIn;
import com.erp_maya.platform.dto.PlatformFelDtos.CompanyFelView;
import com.erp_maya.platform.dto.PlatformFelDtos.Issuer;
import com.erp_maya.platform.security.PlatformException;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Certificadores FEL desde la consola: el registro y el que usa cada empresa. */
@Singleton
public class PlatformFelService {

    private static final String MODULO = "fel";
    private static final Set<String> AMBIENTES = Set.of(FelSettingsService.PRUEBAS, FelSettingsService.PRODUCCION);
    /** Usuario y contraseña; cifrada, una más larga podría no caber en su columna. */
    private static final int MAXIMO_CREDENCIAL = 120;
    private static final BigDecimal TOPE_MAXIMO = new BigDecimal("999999999");

    private final FelCertifierRepository certificadores;
    private final CompanyFelSettingsRepository asignaciones;
    private final CompanyRepository empresas;
    private final SubscriptionService suscripciones;
    private final FelSettingsService ajustes;
    private final CredentialCipher cifrado;
    private final FelDocumentRepository documentos;

    public PlatformFelService(FelCertifierRepository certificadores, CompanyFelSettingsRepository asignaciones,
                              CompanyRepository empresas, SubscriptionService suscripciones,
                              FelSettingsService ajustes, CredentialCipher cifrado, FelDocumentRepository documentos) {
        this.certificadores = certificadores;
        this.asignaciones = asignaciones;
        this.empresas = empresas;
        this.suscripciones = suscripciones;
        this.ajustes = ajustes;
        this.cifrado = cifrado;
        this.documentos = documentos;
    }

    // ── Registro ──

    @Transactional
    public CatalogView catalog() {
        List<CertifierView> lista = certificadores.findAll().stream()
                .sorted(Comparator.comparing(FelCertifier::getName, String.CASE_INSENSITIVE_ORDER))
                .map(this::vista).toList();
        return new CatalogView(lista, FelSettingsService.INTEGRADOS, cifrado.disponible());
    }

    @Transactional
    public CertifierView create(CertifierIn in, String operador) {
        Map<String, String> f = new LinkedHashMap<>();
        String code = texto(in.code());
        if (code == null || !FelSettingsService.INTEGRADOS.contains(code)) {
            f.put("code", "Elige un certificador que el sistema sepa llamar");
        } else if (certificadores.findByCode(code).isPresent()) {
            String m = "Ese certificador ya está registrado";
            throw PlatformException.conflict("CERTIFIER_TAKEN", m, Map.of("code", m));
        }
        validarNombre(in.name(), f);
        validarUrl("testUrl", in.testUrl(), f);
        validarUrl("prodUrl", in.prodUrl(), f);
        if (!f.isEmpty()) throw PlatformException.validation(f);
        FelCertifier c = new FelCertifier();
        c.setCode(code);
        aplicar(c, in, operador);
        return vista(certificadores.save(c));
    }

    @Transactional
    public CertifierView update(Long id, CertifierIn in, String operador) {
        FelCertifier c = certificadores.findById(id)
                .orElseThrow(() -> PlatformException.notFound("El certificador no existe"));
        Map<String, String> f = new LinkedHashMap<>();
        if (in.name() != null) validarNombre(in.name(), f);
        if (in.testUrl() != null) validarUrl("testUrl", in.testUrl(), f);
        if (in.prodUrl() != null) validarUrl("prodUrl", in.prodUrl(), f);
        if (!f.isEmpty()) throw PlatformException.validation(f);
        if (Boolean.FALSE.equals(in.active()) && c.isActive()) {
            long usan = asignaciones.countInUse(c.getCode());
            if (usan > 0) {
                throw PlatformException.conflict("CERTIFIER_IN_USE", (usan == 1 ? "Lo usa una empresa" : "Lo usan " + usan + " empresas")
                        + ": hay que quitárselo antes de desactivarlo", null);
            }
        }
        aplicar(c, in, operador);
        return vista(certificadores.update(c));
    }

    private static void aplicar(FelCertifier c, CertifierIn in, String operador) {
        if (in.name() != null) c.setName(in.name().trim());
        if (in.testUrl() != null) c.setTestUrl(in.testUrl().trim());
        if (in.prodUrl() != null) c.setProdUrl(in.prodUrl().trim());
        if (in.active() != null) c.setActive(in.active());
        c.setUpdatedBy(operador);
    }

    // ── Asignación por empresa ──

    /** Las empresas con FEL en su plan y las que tienen un certificador, sin las canceladas. */
    @Transactional
    public List<CompanyFelView> companies() {
        return empresas.findAll().stream()
                .filter(e -> !CompanyRules.CANCELLED.equals(e.getStatus()))
                .sorted(Comparator.comparing(Company::getName, String.CASE_INSENSITIVE_ORDER))
                .map(this::vista)
                .filter(v -> v.moduleEnabled() || v.certifier() != null)
                .toList();
    }

    @Transactional
    public CompanyFelView get(Long companyId) {
        return vista(empresa(companyId));
    }

    @Transactional
    public CompanyFelView save(Long companyId, CompanyFelIn in, String operador) {
        Company empresa = empresa(companyId);
        CompanyFelSettings previa = asignaciones.findById(companyId).orElse(null);
        if (in.certifierId() == null && previa == null) return vista(empresa);
        CompanyFelSettings a = previa == null ? new CompanyFelSettings() : previa;
        a.setCompanyId(companyId);
        String antes = a.getProvider() + a.getEnvironment();
        if (in.certifierId() == null) quitar(a); else asignar(a, in);
        // Una factura solo sale por donde se emitió: en otro ambiente se quedaría sin certificar para siempre.
        long pendientes = porSalir(companyId);
        if (pendientes > 0 && !antes.equals(a.getProvider() + a.getEnvironment())) {
            throw PlatformException.conflict("FEL_PENDING", (pendientes == 1 ? "Hay una factura" : "Hay " + pendientes + " facturas")
                    + " por certificar con la cuenta actual. Reenvíalas o anúlalas en el ERP antes de cambiarla.", null);
        }
        a.setUpdatedBy(operador);
        if (previa == null) asignaciones.save(a); else asignaciones.update(a);
        asignaciones.flush();
        return vista(empresa);
    }

    /** Sin certificador las credenciales no sirven para nada: no se quedan guardadas. */
    private static void quitar(CompanyFelSettings a) {
        a.setProvider(FelSettingsService.SIMULADO);
        a.setEnvironment(FelSettingsService.PRUEBAS);
        a.setUsername(null);
        a.setPasswordEnc(null);
        a.setCertify(false);
    }

    private long porSalir(Long companyId) {
        return documentos.countByCompanyIdAndStatusIn(companyId, List.of(FelStatus.PENDIENTE, FelStatus.RECHAZADO));
    }

    private void asignar(CompanyFelSettings a, CompanyFelIn in) {
        Map<String, String> f = new LinkedHashMap<>();
        FelCertifier c = certificadores.findById(in.certifierId()).orElse(null);
        if (c == null || !c.isActive()) f.put("certifierId", "Elige un certificador activo");
        String ambiente = texto(in.environment());
        if (ambiente == null || !AMBIENTES.contains(ambiente)) f.put("environment", "Elige pruebas o producción");
        String usuario = texto(in.username());
        if (usuario != null && usuario.length() > MAXIMO_CREDENCIAL) f.put("username", "Máximo " + MAXIMO_CREDENCIAL + " caracteres");
        String clave = in.password() == null || in.password().isBlank() ? null : in.password();
        if (clave != null && clave.length() > MAXIMO_CREDENCIAL) f.put("password", "Máximo " + MAXIMO_CREDENCIAL + " caracteres");

        // La contraseña guardada es de un certificador y un ambiente: en otro es otra cuenta.
        boolean conservaClave = clave == null && !FelSettingsService.SIMULADO.equals(a.getProvider()) && a.getPasswordEnc() != null;
        if (conservaClave && c != null && ambiente != null
                && !(c.getCode().equals(a.getProvider()) && ambiente.equals(a.getEnvironment()))) {
            f.put("password", "La contraseña guardada es de otro certificador o ambiente: escribe la nueva");
        }
        if (in.issuer() != null) validarEmisor(in.issuer(), f);
        if (!f.isEmpty()) throw PlatformException.validation(f);
        if (clave != null && !cifrado.disponible()) {
            throw PlatformException.conflict("CREDENTIALS_KEY_MISSING",
                    "El servidor no tiene CREDENTIALS_KEY: no puede guardar la contraseña", null);
        }

        a.setProvider(c.getCode());
        a.setEnvironment(ambiente);
        a.setUsername(usuario);
        if (!conservaClave) a.setPasswordEnc(clave == null ? null : cifrado.cifrar(clave));
        if (in.issuer() != null) aplicarEmisor(a, in.issuer());
        if (in.certify() != null) a.setCertify(in.certify());
        if (a.isCertify()) exigirParaCertificar(a);
    }

    private static void aplicarEmisor(CompanyFelSettings a, Issuer e) {
        a.setIssuerName(texto(e.name()));
        a.setIsrPhrase(e.isrPhrase());
        a.setIvaWithholder(Boolean.TRUE.equals(e.ivaWithholder()));
        a.setEstablishmentCode(e.establishmentCode());
        a.setEstablishmentName(texto(e.establishmentName()));
        a.setAddress(texto(e.address()));
        a.setPostalCode(texto(e.postalCode()));
        a.setMunicipality(texto(e.municipality()));
        a.setDepartment(texto(e.department()));
        a.setFinalConsumerMax(e.finalConsumerMax());
    }

    /** Con la certificación activa, una venta sin alguno de estos datos no tendría factura. */
    private void exigirParaCertificar(CompanyFelSettings a) {
        Map<String, String> f = new LinkedHashMap<>();
        String obligatorio = "Hace falta para certificar";
        if (a.getUsername() == null) f.put("username", obligatorio);
        if (a.getPasswordEnc() == null) f.put("password", obligatorio);
        if (texto(a.getIssuerName()) == null) f.put("issuer.name", obligatorio);
        if (a.getIsrPhrase() == null) f.put("issuer.isrPhrase", obligatorio);
        if (a.getEstablishmentCode() == null) f.put("issuer.establishmentCode", obligatorio);
        if (texto(a.getEstablishmentName()) == null) f.put("issuer.establishmentName", obligatorio);
        if (texto(a.getAddress()) == null) f.put("issuer.address", obligatorio);
        if (texto(a.getPostalCode()) == null) f.put("issuer.postalCode", obligatorio);
        if (texto(a.getMunicipality()) == null) f.put("issuer.municipality", obligatorio);
        if (texto(a.getDepartment()) == null) f.put("issuer.department", obligatorio);

        String cuenta = ajustes.nitDeLaCuenta(a.getCompanyId(), a.getUsername());
        if (!NitGuatemala.esValido(cuenta)) {
            f.put("certify", "Falta un NIT válido de la empresa: se corrige en el ERP, en Configuración → Empresa");
        } else if (FelSettingsService.PRODUCCION.equals(a.getEnvironment()) && !cuenta.equals(ajustes.nitEmisor(a.getCompanyId()))) {
            f.put("username", "En producción la cuenta tiene que ser del NIT de la empresa: esta es del " + cuenta);
        }
        if (!f.isEmpty()) throw PlatformException.validation(f);
    }

    private static void validarEmisor(Issuer e, Map<String, String> f) {
        largo("issuer.name", e.name(), 100, f);
        largo("issuer.establishmentName", e.establishmentName(), 100, f);
        largo("issuer.address", e.address(), 100, f);
        largo("issuer.municipality", e.municipality(), 50, f);
        largo("issuer.department", e.department(), 50, f);
        if (e.isrPhrase() != null && e.isrPhrase() != 1 && e.isrPhrase() != 2) f.put("issuer.isrPhrase", "Elige pagos trimestrales o retención definitiva");
        if (e.establishmentCode() != null && (e.establishmentCode() < 1 || e.establishmentCode() > 9999)) {
            f.put("issuer.establishmentCode", "Número entre 1 y 9999");
        }
        if (texto(e.postalCode()) != null && !e.postalCode().trim().matches("\\d{5}")) f.put("issuer.postalCode", "Son cinco dígitos");
        if (e.finalConsumerMax() != null && (e.finalConsumerMax().signum() <= 0 || e.finalConsumerMax().compareTo(TOPE_MAXIMO) > 0)) {
            f.put("issuer.finalConsumerMax", "Un monto mayor que cero, o vacío para no poner tope");
        }
    }

    private static void largo(String campo, @Nullable String valor, int max, Map<String, String> f) {
        if (valor != null && valor.trim().length() > max) f.put(campo, "Máximo " + max + " caracteres");
    }

    // ── Vistas ──

    private CertifierView vista(FelCertifier c) {
        return new CertifierView(c.getId(), c.getCode(), c.getName(), c.getTestUrl(), c.getProdUrl(),
                c.isActive(), asignaciones.countInUse(c.getCode()));
    }

    private CompanyFelView vista(Company e) {
        CompanyFelSettings a = asignaciones.findById(e.getId()).orElse(null);
        FelCertifier c = a == null ? null : certificadores.findByCode(a.getProvider()).orElse(null);
        boolean asignado = c != null;
        // Lo guardado antes de la consola no tiene autor: sin él, la fecha no dice nada.
        boolean conAutor = a != null && a.getUpdatedBy() != null;
        String nit = ajustes.nitDeLaCuenta(e.getId(), asignado ? a.getUsername() : null);
        return new CompanyFelView(e.getId(), e.getName(), e.getCode(), e.getStatus(),
                suscripciones.modules(e.getId()).contains(MODULO),
                asignado ? new CertifierRef(c.getId(), c.getCode(), c.getName()) : null,
                asignado ? a.getEnvironment() : null, asignado ? a.getUsername() : null,
                asignado && a.getPasswordEnc() != null, nit, NitGuatemala.esValido(nit),
                asignado && a.isCertify(), a == null ? null : emisor(a), porSalir(e.getId()),
                conAutor ? a.getUpdatedBy() : null, conAutor ? a.getUpdatedAt() : null);
    }

    private static Issuer emisor(CompanyFelSettings a) {
        return new Issuer(a.getIssuerName(), a.getIsrPhrase(), a.isIvaWithholder(), a.getEstablishmentCode(),
                a.getEstablishmentName(), a.getAddress(), a.getPostalCode(), a.getMunicipality(), a.getDepartment(),
                a.getFinalConsumerMax());
    }

    private Company empresa(Long id) {
        return empresas.findById(id).orElseThrow(() -> PlatformException.notFound("La empresa no existe"));
    }

    // ── Validación ──

    private static void validarNombre(@Nullable String nombre, Map<String, String> f) {
        String v = texto(nombre);
        if (v == null) f.put("name", "El nombre es obligatorio");
        else if (v.length() > 80) f.put("name", "Máximo 80 caracteres");
    }

    private static void validarUrl(String campo, @Nullable String url, Map<String, String> f) {
        String v = texto(url);
        if (v == null || v.length() > 300 || !urlValida(v)) {
            f.put(campo, "Dirección https válida, sin parámetros");
        }
    }

    /**
     * Por ahí viajan las credenciales de las empresas: https siempre, y http solo
     * hacia la propia máquina (un doble del certificador en pruebas).
     */
    static boolean urlValida(String url) {
        try {
            URI u = new URI(url);
            if (u.getHost() == null || u.getRawUserInfo() != null || u.getRawQuery() != null || u.getRawFragment() != null) {
                return false;
            }
            boolean local = "localhost".equals(u.getHost()) || "127.0.0.1".equals(u.getHost());
            return "https".equalsIgnoreCase(u.getScheme()) || (local && "http".equalsIgnoreCase(u.getScheme()));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private static @Nullable String texto(@Nullable String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
