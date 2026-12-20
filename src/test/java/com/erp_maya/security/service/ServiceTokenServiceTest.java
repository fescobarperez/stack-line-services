package com.erp_maya.security.service;

import com.erp_maya.security.permission.PermissionGuard;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Reglas del token de servicio que usa agents-services: la llave debe coincidir
 * exactamente (una llave vacía nunca sirve de comodín) y solo las empresas en
 * prueba o activas reciben token.
 */
class ServiceTokenServiceTest {

    @Test
    void laLlaveDebeCoincidirExactamente() {
        assertTrue(ServiceTokenService.llaveValida("k-123456789", "k-123456789"));
        assertFalse(ServiceTokenService.llaveValida("k-123456789", "k-12345678"));
        assertFalse(ServiceTokenService.llaveValida("k-123456789", "K-123456789"));
        assertFalse(ServiceTokenService.llaveValida("k-123456789", null));
    }

    @Test
    void sinLlaveConfiguradaNadieEntra() {
        assertFalse(ServiceTokenService.llaveValida("", ""));
        assertFalse(ServiceTokenService.llaveValida(null, null));
        assertFalse(ServiceTokenService.llaveValida("  ", "  "));
    }

    @Test
    void soloEmpresasActivasOEnPrueba() {
        assertTrue(ServiceTokenService.empresaHabilitada("active"));
        assertTrue(ServiceTokenService.empresaHabilitada("trial"));
        assertFalse(ServiceTokenService.empresaHabilitada("suspended"));
        assertFalse(ServiceTokenService.empresaHabilitada("cancelled"));
        assertFalse(ServiceTokenService.empresaHabilitada(null));
    }

    @Test
    void elAsistenteAgendaPeroNoVeElExpedienteClinico() {
        List<String> p = ServiceTokenService.PERMISOS_INICIALES;
        assertTrue(p.contains("agenda|crear"));
        assertTrue(p.contains("patients|crear"));
        assertFalse(p.stream().anyMatch(x -> x.startsWith("clinical_record")));
        assertFalse(p.stream().anyMatch(x -> x.startsWith("agenda_config")));
        assertFalse(p.contains("*"));
    }

    /**
     * Las llamadas que TINO hace con el token del asistente cuando atiende
     * clientes (agents-services, ErpHttpClient). Si el rol inicial no las
     * cubre, una empresa en «aplicar» deja de cotizar por WhatsApp.
     */
    @Test
    void elRolInicialCubreLoQueYaHaciaConClientes() {
        String[][] rutas = {
            {"GET", "/api/products"}, {"GET", "/api/products/5"}, {"GET", "/api/stock"}, {"GET", "/api/categories"},
            {"GET", "/api/company"}, {"GET", "/api/company/ai-limit"}, {"GET", "/api/product-templates/by-product/5"},
            {"GET", "/api/clients/by-phone/55551234"}, {"GET", "/api/clients"}, {"GET", "/api/clients/5"},
            {"POST", "/api/clients"}, {"POST", "/api/leads"}, {"POST", "/api/products/proposals"},
            {"POST", "/api/quotes/preview"}, {"POST", "/api/quotes"}, {"PUT", "/api/quotes/5"}, {"GET", "/api/quotes/5"},
            {"POST", "/api/quotes/5/template-items"}, {"PUT", "/api/quotes/5/template-items/6"}, {"PUT", "/api/quotes/5/design"},
            {"POST", "/api/quotes/5/finalize"}, {"POST", "/api/quotes/5/reopen"}, {"GET", "/api/quotes/by-client/5"},
            {"POST", "/api/quotes/5/change-requests"}, {"GET", "/api/quotes/5/change-requests"},
            {"POST", "/api/quotes/5/client-approve"}, {"POST", "/api/quotes/5/client-reject"},
            {"POST", "/api/quotes/5/client-reason"}, {"GET", "/api/quotes/5/pdf"}, {"POST", "/api/quotes/5/notes"},
            {"GET", "/api/quotes/5/client-prices"}, {"POST", "/api/quotes/client-prices/preview"},
            {"POST", "/api/quotes/client-prices/preview/batch"},
            {"GET", "/api/salud/availability"}, {"POST", "/api/salud/appointments"}, {"POST", "/api/salud/patients"},
            {"GET", "/api/agent/attachments/5"},
        };
        Set<String> permisos = Set.copyOf(ServiceTokenService.PERMISOS_INICIALES);
        for (String[] r : rutas) {
            assertTrue(PermissionGuard.decide(r[0], r[1], permisos).allowed(), r[0] + " " + r[1]);
        }
    }
}
