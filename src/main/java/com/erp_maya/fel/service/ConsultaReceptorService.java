package com.erp_maya.fel.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.digifact.DigifactClient;
import com.erp_maya.fel.dto.FelSettingsDtos;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Nombre fiscal de un NIT, consultado al certificador de la empresa.
 *
 * Nunca lanza por el resultado: un NIT inválido, uno que la SAT no tiene, una
 * empresa sin certificador o Digifact caído vuelven como `estado`, para que
 * la pantalla deje escribir el nombre a mano en vez de trabarse.
 *
 * Sin @Transactional a propósito: la llamada HTTP no debe retener una
 * conexión de la base. Las credenciales se leen en FelSettingsService.
 */
@Singleton
public class ConsultaReceptorService {

    public static final String ENCONTRADO = "ENCONTRADO";
    public static final String NO_ENCONTRADO = "NO_ENCONTRADO";
    public static final String NIT_INVALIDO = "NIT_INVALIDO";
    public static final String NO_CONFIGURADO = "NO_CONFIGURADO";
    public static final String ERROR = "ERROR";

    private static final Logger LOG = LoggerFactory.getLogger(ConsultaReceptorService.class);
    /** Un nombre fiscal casi nunca cambia; una hora ahorra consultas al teclear y borrar. */
    private static final Duration VIGENCIA_CACHE = Duration.ofHours(1);
    private static final int MAXIMO_CACHE = 5_000;

    private record EnCache(String nombre, Instant guardado) {}

    private final FelSettingsService ajustes;
    private final DigifactClient digifact;
    private final TenantContext tenant;
    private final Map<String, EnCache> cache = new ConcurrentHashMap<>();

    public ConsultaReceptorService(FelSettingsService ajustes, DigifactClient digifact, TenantContext tenant) {
        this.ajustes = ajustes;
        this.digifact = digifact;
        this.tenant = tenant;
    }

    public FelSettingsDtos.Receptor consultar(String nitCrudo) {
        String nit = NitGuatemala.normalizar(nitCrudo);
        if (nit.isEmpty()) {
            return new FelSettingsDtos.Receptor(NIT_INVALIDO, nit, null, "Escribe un NIT.");
        }
        if (NitGuatemala.esConsumidorFinal(nit)) {
            return new FelSettingsDtos.Receptor(ENCONTRADO, nit, "Consumidor final", null);
        }
        if (!NitGuatemala.esValido(nit)) {
            return new FelSettingsDtos.Receptor(NIT_INVALIDO, nit, null,
                    "El NIT " + nit + " no es válido: revisa el dígito verificador.");
        }

        Long companyId = tenant.getCompanyId();
        String llave = companyId + "|" + nit;
        EnCache guardado = cache.get(llave);
        if (guardado != null && guardado.guardado().plus(VIGENCIA_CACHE).isAfter(Instant.now())) {
            return new FelSettingsDtos.Receptor(ENCONTRADO, nit, guardado.nombre(), null);
        }

        Optional<FelSettingsService.Credenciales> cred;
        try {
            cred = ajustes.credenciales(companyId);
        } catch (IllegalStateException e) {
            // Contraseña ilegible o sin CREDENTIALS_KEY. El detalle es para quien
            // administra el certificador: lo ve al probar la conexión en la consola.
            LOG.warn("No se pudo usar el certificador de la empresa {}: {}", companyId, e.getMessage());
            return new FelSettingsDtos.Receptor(ERROR, nit, null,
                    "No se pudo entrar al certificador de la empresa. Avisa a Stackline y escribe el nombre a mano.");
        }
        if (cred.isEmpty()) {
            return new FelSettingsDtos.Receptor(NO_CONFIGURADO, nit, null,
                    "La consulta de NIT necesita un certificador. Lo asigna Stackline a cada empresa.");
        }
        FelSettingsService.Credenciales c = cred.get();
        if (c.nitEmisor() == null || !NitGuatemala.esValido(c.nitEmisor())) {
            return new FelSettingsDtos.Receptor(NO_CONFIGURADO, nit, null,
                    "Falta un NIT válido de la empresa en Configuración → Empresa.");
        }

        try {
            Optional<DigifactClient.Contribuyente> r = digifact.consultarNit(
                    new DigifactClient.Credenciales(c.url(), c.nitEmisor(), c.usuario(), c.clave()), nit);
            if (r.isEmpty()) {
                return new FelSettingsDtos.Receptor(NO_ENCONTRADO, nit, null,
                        "La SAT no tiene registrado el NIT " + nit + ".");
            }
            guardar(llave, r.get().nombre());
            return new FelSettingsDtos.Receptor(ENCONTRADO, nit, r.get().nombre(), null);
        } catch (DigifactClient.DigifactException e) {
            LOG.warn("Consulta de NIT {} para la empresa {} falló: {}", nit, companyId, e.getMessage());
            return new FelSettingsDtos.Receptor(ERROR, nit, null, e.getMessage());
        }
    }

    /** Prueba las credenciales guardadas de una empresa, sin consultar nada. La pide la consola. */
    public FelSettingsDtos.TestResult probar(Long companyId) {
        try {
            Optional<FelSettingsService.Credenciales> cred = ajustes.credenciales(companyId);
            if (cred.isEmpty()) {
                return new FelSettingsDtos.TestResult(false,
                        "Asigna el certificador con su usuario y su contraseña antes de probar.");
            }
            FelSettingsService.Credenciales c = cred.get();
            if (c.nitEmisor() == null || !NitGuatemala.esValido(c.nitEmisor())) {
                return new FelSettingsDtos.TestResult(false,
                        "Falta un NIT válido de la empresa: se corrige en el ERP, en Configuración → Empresa.");
            }
            DigifactClient.Credenciales cuenta = new DigifactClient.Credenciales(c.url(), c.nitEmisor(), c.usuario(), c.clave());
            digifact.probar(cuenta);
            return new FelSettingsDtos.TestResult(true, "Conexión correcta con " + c.certificador() + " ("
                    + (FelSettingsService.PRODUCCION.equals(c.ambiente()) ? "producción" : "pruebas") + ").", nombreDe(cuenta));
        } catch (IllegalStateException | DigifactClient.DigifactException e) {
            return new FelSettingsDtos.TestResult(false, e.getMessage());
        }
    }

    /** Cómo tiene la SAT al dueño de la cuenta, para no escribirlo a mano. La conexión ya sirvió: sin él no falla la prueba. */
    private @Nullable String nombreDe(DigifactClient.Credenciales c) {
        try {
            return digifact.consultarNit(c, c.nitEmisor()).map(DigifactClient.Contribuyente::nombre).orElse(null);
        } catch (DigifactClient.DigifactException e) {
            return null;
        }
    }

    private void guardar(String llave, String nombre) {
        // Tope simple: si se llena, se vacía. No vale la pena un LRU para esto.
        if (cache.size() >= MAXIMO_CACHE) cache.clear();
        cache.put(llave, new EnCache(nombre, Instant.now()));
    }
}
