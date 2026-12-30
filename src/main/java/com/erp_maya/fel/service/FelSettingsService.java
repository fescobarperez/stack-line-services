package com.erp_maya.fel.service;

import com.erp_maya.common.CredentialCipher;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.domain.Establishment;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.fel.digifact.DigifactClient;
import com.erp_maya.fel.domain.CompanyFelSettings;
import com.erp_maya.fel.domain.FelCertifier;
import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.repository.CompanyFelSettingsRepository;
import com.erp_maya.fel.repository.FelCertifierRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * El certificador FEL que usa cada empresa. Se registra y se asigna desde la
 * consola (PlatformFelService); aquí solo se lee.
 */
@Singleton
public class FelSettingsService {

    public static final String SIMULADO = "simulado";
    public static final String DIGIFACT = "digifact";
    public static final String PRUEBAS = "pruebas";
    public static final String PRODUCCION = "produccion";

    /**
     * Certificadores con su integración programada: los únicos que la consola
     * puede registrar. Al sumar uno, ConsultaReceptorService debe saber llamarlo.
     */
    public static final List<String> INTEGRADOS = List.of(DIGIFACT);

    /**
     * Lo que necesita el cliente del certificador, con la contraseña ya
     * descifrada. Solo para uso interno: nunca se serializa.
     */
    public record Credenciales(String certificador, String ambiente, String url,
                               String usuario, String clave, String nitEmisor) {}

    private final CompanyFelSettingsRepository repo;
    private final FelCertifierRepository certificadores;
    private final CompanySettingRepository ajustes;
    private final CompanyRepository empresas;
    private final CredentialCipher cifrado;
    private final TenantContext tenant;

    public FelSettingsService(CompanyFelSettingsRepository repo, FelCertifierRepository certificadores,
                              CompanySettingRepository ajustes, CompanyRepository empresas,
                              CredentialCipher cifrado, TenantContext tenant) {
        this.repo = repo;
        this.certificadores = certificadores;
        this.ajustes = ajustes;
        this.empresas = empresas;
        this.cifrado = cifrado;
        this.tenant = tenant;
    }

    /** Qué certificador tiene la empresa del usuario, sin sus credenciales. */
    @Transactional
    public FelSettingsDtos.Response get() {
        Long companyId = tenant.getCompanyId();
        return repo.findById(companyId)
                .flatMap(f -> certificadores.findByCode(f.getProvider()).map(c -> {
                    boolean emite = f.isCertify() && faltaDelEmisor(f).isEmpty();
                    return new FelSettingsDtos.Response(c.getCode(), c.getName(), f.getEnvironment(), modo(companyId),
                            emite ? nitDeLaCuenta(companyId, f.getUsername()) : null, emite ? f.getIssuerName() : null,
                            emite ? f.getEstablishmentCode() + " · " + f.getEstablishmentName() : null,
                            emite ? DteRules.textoDe(DteRules.frases(f.getIsrPhrase(), f.isIvaWithholder())) : null);
                }))
                .orElseGet(() -> new FelSettingsDtos.Response(SIMULADO, null, null, SIMULADO, null, null, null, null));
    }

    /**
     * Credenciales listas para llamar al certificador, o vacío si la empresa
     * sigue en modo simulado, le falta usuario o contraseña, o su certificador
     * está inactivo. Lanza si la contraseña no se puede descifrar: es un
     * problema que hay que ver.
     */
    @Transactional
    public Optional<Credenciales> credenciales(Long companyId) {
        CompanyFelSettings f = repo.findById(companyId).orElse(null);
        if (f == null || f.getUsername() == null || f.getPasswordEnc() == null) return Optional.empty();
        return certificadores.findByCode(f.getProvider())
                .filter(c -> c.isActive() && INTEGRADOS.contains(c.getCode()))
                .map(c -> new Credenciales(c.getName(), f.getEnvironment(), url(c, f.getEnvironment()),
                        f.getUsername(), cifrado.descifrar(f.getPasswordEnc()), nitDeLaCuenta(companyId, f.getUsername())));
    }

    /**
     * Contra qué certifica la empresa: «pruebas» o «produccion» si se activó en la consola; si no, «simulado».
     * Que falte la contraseña o el certificador esté caído no lo cambia: simular sin avisar sería
     * entregar facturas que no existen.
     */
    @Transactional
    public String modo(Long companyId) {
        return repo.findById(companyId).filter(CompanyFelSettings::isCertify).map(CompanyFelSettings::getEnvironment).orElse(SIMULADO);
    }

    /** Desde qué total la factura exige NIT o DPI; nulo = sin tope. */
    @Transactional
    public @Nullable BigDecimal topeConsumidorFinal(Long companyId) {
        return repo.findById(companyId).map(CompanyFelSettings::getFinalConsumerMax).orElse(null);
    }

    /**
     * Quién factura y desde dónde. En producción, el establecimiento de la sucursal si lo tiene; lo que le
     * falte, y toda empresa en pruebas (Digifact da una cuenta genérica con el suyo), lo de la consola.
     *
     * Sin @Transactional a propósito: se llama dentro de la de {@link FelOutbox}, que atrapa la excepción para
     * guardar el motivo. Pasando por el proxy, esa transacción quedaría marcada para deshacerse.
     */
    public Dte.Emisor emisor(Long companyId, @Nullable Branch sucursal) {
        CompanyFelSettings f = repo.findById(companyId).orElseThrow(() -> new IllegalStateException("La empresa no tiene certificador asignado."));
        List<String> falta = faltaDelEmisor(f);
        if (!falta.isEmpty()) {
            throw new IllegalStateException("Faltan datos del emisor: " + String.join(", ", falta) + ". Los completa Stackline.");
        }
        Establishment e = sucursal == null || !PRODUCCION.equals(f.getEnvironment()) ? null : sucursal.getEstablishment();
        boolean propio = e != null && e.getSatCode() != null;
        return new Dte.Emisor(NitGuatemala.normalizar(nitDeLaCuenta(companyId, f.getUsername())).replaceFirst("^0+(?=.)", ""), f.getIssuerName(),
                propio ? e.getSatCode() : f.getEstablishmentCode(),
                propio ? primero(e.getCommercialName(), f.getEstablishmentName()) : f.getEstablishmentName(),
                new Dte.Direccion(DteRules.recortar(propio ? primero(e.getAddress(), f.getAddress()) : f.getAddress(), 100),
                        propio ? primero(e.getPostalCode(), f.getPostalCode()) : f.getPostalCode(),
                        propio ? primero(e.getMunicipality(), f.getMunicipality()) : f.getMunicipality(),
                        propio ? primero(e.getDepartment(), f.getDepartment()) : f.getDepartment()),
                DteRules.frases(f.getIsrPhrase(), f.isIvaWithholder()));
    }

    /** Qué datos del emisor faltan para poder certificar, dichos como en la consola. */
    public static List<String> faltaDelEmisor(CompanyFelSettings f) {
        List<String> falta = new ArrayList<>();
        if (vacio(f.getIssuerName())) falta.add("nombre del emisor");
        if (f.getIsrPhrase() == null) falta.add("régimen del ISR");
        if (f.getEstablishmentCode() == null) falta.add("número de establecimiento");
        if (vacio(f.getEstablishmentName())) falta.add("nombre comercial");
        if (vacio(f.getAddress())) falta.add("dirección");
        if (vacio(f.getPostalCode())) falta.add("código postal");
        if (vacio(f.getMunicipality())) falta.add("municipio");
        if (vacio(f.getDepartment())) falta.add("departamento");
        return falta;
    }

    private static boolean vacio(@Nullable String s) {
        return s == null || s.isBlank();
    }

    private static String primero(@Nullable String a, String b) {
        return vacio(a) ? b : a.trim();
    }

    private static String url(FelCertifier c, String ambiente) {
        return PRODUCCION.equals(ambiente) ? c.getProdUrl() : c.getTestUrl();
    }

    /** El NIT con que entra al certificador: el de la empresa, salvo que el usuario ya traiga el suyo. */
    public @Nullable String nitDeLaCuenta(Long companyId, @Nullable String usuario) {
        return DigifactClient.nitDeLaCuenta(usuario, nitEmisor(companyId));
    }

    /**
     * El NIT de la empresa: el de Configuración → Empresa si está, si no el
     * con que se dio de alta. Es el mismo criterio del PDF de cotización.
     */
    public String nitEmisor(Long companyId) {
        String delAjuste = ajustes.findByCompanyIdAndSettingKey(companyId, "company.nit")
                .map(s -> s.getSettingValue())
                .filter(v -> v != null && !v.isBlank())
                .orElse(null);
        if (delAjuste != null) return NitGuatemala.normalizar(delAjuste);
        return empresas.findById(companyId)
                .map(c -> c.getNit())
                .filter(v -> v != null && !v.isBlank())
                .map(NitGuatemala::normalizar)
                .orElse(null);
    }
}
