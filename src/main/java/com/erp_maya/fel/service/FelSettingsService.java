package com.erp_maya.fel.service;

import com.erp_maya.common.CredentialCipher;
import com.erp_maya.common.TenantContext;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.fel.domain.CompanyFelSettings;
import com.erp_maya.fel.dto.FelSettingsDtos;
import com.erp_maya.fel.repository.CompanyFelSettingsRepository;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.util.Optional;
import java.util.Set;

/** Lee y guarda el certificador FEL del inquilino actual. */
@Singleton
public class FelSettingsService {

    public static final String SIMULADO = "simulado";
    public static final String DIGIFACT = "digifact";
    public static final String PRUEBAS = "pruebas";
    public static final String PRODUCCION = "produccion";

    private static final Set<String> PROVEEDORES = Set.of(SIMULADO, DIGIFACT);
    private static final Set<String> AMBIENTES = Set.of(PRUEBAS, PRODUCCION);

    /**
     * Lo que necesita el cliente del certificador, con la contraseña ya
     * descifrada. Solo para uso interno: nunca se serializa.
     */
    public record Credenciales(String proveedor, String ambiente, String usuario,
                               String clave, String nitEmisor) {}

    private final CompanyFelSettingsRepository repo;
    private final CompanySettingRepository ajustes;
    private final CompanyRepository empresas;
    private final CredentialCipher cifrado;
    private final TenantContext tenant;

    public FelSettingsService(CompanyFelSettingsRepository repo, CompanySettingRepository ajustes,
                              CompanyRepository empresas, CredentialCipher cifrado, TenantContext tenant) {
        this.repo = repo;
        this.ajustes = ajustes;
        this.empresas = empresas;
        this.cifrado = cifrado;
        this.tenant = tenant;
    }

    /** La configuración, o la simulada por defecto si la empresa no tiene. */
    @Transactional
    public FelSettingsDtos.Response get() {
        Long companyId = tenant.getCompanyId();
        CompanyFelSettings f = repo.findById(companyId).orElseGet(CompanyFelSettings::new);
        return toResponse(f, nitEmisor(companyId));
    }

    @Transactional
    public FelSettingsDtos.Response save(FelSettingsDtos.Request req) {
        Long companyId = tenant.getCompanyId();
        CompanyFelSettings f = repo.findById(companyId).orElseGet(() -> {
            CompanyFelSettings nuevo = new CompanyFelSettings();
            nuevo.setCompanyId(companyId);
            return nuevo;
        });
        boolean esNuevo = f.getCreatedAt() == null;

        f.setProvider(validar(req.provider(), PROVEEDORES, SIMULADO, "El certificador debe ser 'simulado' o 'digifact'."));
        f.setEnvironment(validar(req.environment(), AMBIENTES, PRUEBAS, "El ambiente debe ser 'pruebas' o 'produccion'."));
        f.setUsername(limpiar(req.username()));

        // Contraseña: en blanco conserva la que había, igual que el correo.
        if (Boolean.TRUE.equals(req.clearPassword())) {
            f.setPasswordEnc(null);
        } else if (req.password() != null && !req.password().isBlank()) {
            f.setPasswordEnc(cifrado.cifrar(req.password()));
        }

        if (DIGIFACT.equals(f.getProvider()) && f.getUsername() == null) {
            throw new IllegalStateException("Para usar Digifact hace falta el usuario que te asignó el certificador.");
        }
        return toResponse(esNuevo ? repo.save(f) : repo.update(f), nitEmisor(companyId));
    }

    /**
     * Credenciales listas para llamar al certificador, o vacío si la empresa
     * sigue en modo simulado o le falta usuario o contraseña. Lanza si la
     * contraseña no se puede descifrar: es un problema que hay que ver.
     */
    @Transactional
    public Optional<Credenciales> credenciales(Long companyId) {
        return repo.findById(companyId)
                .filter(f -> DIGIFACT.equals(f.getProvider()))
                .filter(f -> f.getUsername() != null && f.getPasswordEnc() != null)
                .map(f -> new Credenciales(f.getProvider(), f.getEnvironment(), f.getUsername(),
                        cifrado.descifrar(f.getPasswordEnc()), nitEmisor(companyId)));
    }

    /**
     * El NIT de la empresa: el de Configuración → Empresa si está, si no el
     * con que se dio de alta. Es el mismo criterio del PDF de cotización.
     */
    private String nitEmisor(Long companyId) {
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

    private static String validar(String valor, Set<String> permitidos, String porDefecto, String error) {
        String v = valor == null ? "" : valor.trim().toLowerCase();
        if (v.isBlank()) return porDefecto;
        if (!permitidos.contains(v)) throw new IllegalStateException(error);
        return v;
    }

    private static String limpiar(String v) {
        if (v == null) return null;
        String t = v.trim();
        return t.isEmpty() ? null : t;
    }

    private FelSettingsDtos.Response toResponse(CompanyFelSettings f, String nitEmisor) {
        return new FelSettingsDtos.Response(f.getProvider(), f.getEnvironment(), f.getUsername(),
                f.getPasswordEnc() != null, nitEmisor, cifrado.disponible());
    }
}
