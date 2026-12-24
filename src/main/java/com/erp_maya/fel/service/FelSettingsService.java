package com.erp_maya.fel.service;

import com.erp_maya.common.CredentialCipher;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.fel.domain.CompanyFelSettings;
import com.erp_maya.fel.domain.FelCertifier;
import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.repository.CompanyFelSettingsRepository;
import com.erp_maya.fel.repository.FelCertifierRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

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
        return repo.findById(tenant.getCompanyId())
                .flatMap(f -> certificadores.findByCode(f.getProvider())
                        .map(c -> new FelSettingsDtos.Response(c.getCode(), c.getName(), f.getEnvironment())))
                .orElseGet(() -> new FelSettingsDtos.Response(SIMULADO, null, null));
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
                        f.getUsername(), cifrado.descifrar(f.getPasswordEnc()), nitEmisor(companyId)));
    }

    private static String url(FelCertifier c, String ambiente) {
        return PRODUCCION.equals(ambiente) ? c.getProdUrl() : c.getTestUrl();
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
