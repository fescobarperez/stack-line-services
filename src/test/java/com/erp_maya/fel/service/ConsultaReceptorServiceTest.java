package com.erp_maya.fel.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.digifact.DigifactClient;
import com.erp_maya.fel.dto.FelSettingsDtos;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La consulta nunca lanza por su resultado: cada caso vuelve con un estado
 * que la pantalla sabe tratar (llenar el nombre, avisar o dejar escribirlo).
 */
class ConsultaReceptorServiceTest {

    private Optional<FelSettingsService.Credenciales> credenciales;
    private RuntimeException fallaDigifact;
    private Optional<DigifactClient.Contribuyente> respuesta;
    private final AtomicInteger llamadas = new AtomicInteger();
    private final List<DigifactClient.Credenciales> probadas = new ArrayList<>();
    private ConsultaReceptorService servicio;

    @BeforeEach
    void preparar() {
        credenciales = Optional.of(credenciales("44653948"));
        fallaDigifact = null;
        respuesta = Optional.of(new DigifactClient.Contribuyente("576937K", "Juan Pérez"));

        FelSettingsService ajustes = new FelSettingsService(null, null, null, null, null, null) {
            @Override
            public Optional<Credenciales> credenciales(Long companyId) {
                return credenciales;
            }
        };
        DigifactClient digifact = new DigifactClient() {
            @Override
            public Optional<Contribuyente> consultarNit(Credenciales c, String nit) {
                llamadas.incrementAndGet();
                if (fallaDigifact != null) throw fallaDigifact;
                return respuesta;
            }

            @Override
            public void probar(Credenciales c) {
                probadas.add(c);
                if (fallaDigifact != null) throw fallaDigifact;
            }
        };
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        servicio = new ConsultaReceptorService(ajustes, digifact, tenant);
    }

    @Test
    void encuentraElNombreYLoGuardaUnRato() {
        FelSettingsDtos.Receptor r = servicio.consultar("576937-K");
        assertEquals(ConsultaReceptorService.ENCONTRADO, r.estado());
        assertEquals("Juan Pérez", r.nombre());
        assertEquals("576937K", r.nit());

        servicio.consultar("576937k");
        assertEquals(1, llamadas.get(), "la segunda consulta sale del caché");
    }

    @Test
    void unNitMalTecleadoNoLlegaAlCertificador() {
        FelSettingsDtos.Receptor r = servicio.consultar("576937-0");
        assertEquals(ConsultaReceptorService.NIT_INVALIDO, r.estado());
        assertTrue(r.mensaje().contains("dígito verificador"));
        assertEquals(0, llamadas.get());
    }

    @Test
    void elConsumidorFinalNoSeConsulta() {
        FelSettingsDtos.Receptor r = servicio.consultar("c/f");
        assertEquals(ConsultaReceptorService.ENCONTRADO, r.estado());
        assertEquals("Consumidor final", r.nombre());
        assertEquals(0, llamadas.get());
    }

    @Test
    void sinCertificadorLoDiceSinFallar() {
        credenciales = Optional.empty();
        assertEquals(ConsultaReceptorService.NO_CONFIGURADO, servicio.consultar("576937-K").estado());
    }

    @Test
    void sinNitDeLaEmpresaNoSePuedeAutenticar() {
        credenciales = Optional.of(credenciales(null));
        FelSettingsDtos.Receptor r = servicio.consultar("576937-K");
        assertEquals(ConsultaReceptorService.NO_CONFIGURADO, r.estado());
        assertTrue(r.mensaje().contains("NIT válido de la empresa"));
    }

    @Test
    void laSatSinElNitEsNoEncontrado() {
        respuesta = Optional.empty();
        assertEquals(ConsultaReceptorService.NO_ENCONTRADO, servicio.consultar("576937-K").estado());
    }

    @Test
    void digifactCaidoVuelveComoErrorConSuMensaje() {
        fallaDigifact = new DigifactClient.DigifactException("No se pudo conectar con Digifact.");
        FelSettingsDtos.Receptor r = servicio.consultar("576937-K");
        assertEquals(ConsultaReceptorService.ERROR, r.estado());
        assertEquals("No se pudo conectar con Digifact.", r.mensaje());
    }

    @Test
    void laConsolaPruebaLaConexionDeLaEmpresaQueElige() {
        FelSettingsDtos.TestResult r = servicio.probar(2L);
        assertTrue(r.ok());
        assertEquals("Conexión correcta con Digifact (pruebas).", r.message());
        assertEquals("https://pruebas.digifact.test/api", probadas.get(0).url());

        fallaDigifact = new DigifactClient.DigifactException("Digifact rechazó el usuario o la contraseña (HTTP 401).");
        r = servicio.probar(2L);
        assertFalse(r.ok());
        assertTrue(r.message().contains("HTTP 401"));

        credenciales = Optional.of(credenciales(null));
        assertTrue(servicio.probar(2L).message().contains("Falta un NIT válido"));
        credenciales = Optional.empty();
        assertTrue(servicio.probar(2L).message().contains("Asigna el certificador"));
        assertEquals(2, probadas.size(), "sin datos completos no se llama al certificador");
    }

    @Test
    void elDetalleDeUnaContrasenaIlegibleSoloLoVeLaConsola() {
        FelSettingsService roto = new FelSettingsService(null, null, null, null, null, null) {
            @Override
            public Optional<Credenciales> credenciales(Long companyId) {
                throw new IllegalStateException("No se pudo leer la credencial guardada (¿cambió CREDENTIALS_KEY?).");
            }
        };
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        ConsultaReceptorService s = new ConsultaReceptorService(roto, null, tenant);
        FelSettingsDtos.Receptor r = s.consultar("576937-K");
        assertEquals(ConsultaReceptorService.ERROR, r.estado());
        assertEquals("No se pudo entrar al certificador de la empresa. Avisa a Stackline y escribe el nombre a mano.",
                r.mensaje());
        assertTrue(s.probar(7L).message().contains("CREDENTIALS_KEY"));
    }

    private static FelSettingsService.Credenciales credenciales(String nitEmisor) {
        return new FelSettingsService.Credenciales("Digifact", "pruebas", "https://pruebas.digifact.test/api",
                "USER_TEST", "clave", nitEmisor);
    }
}
