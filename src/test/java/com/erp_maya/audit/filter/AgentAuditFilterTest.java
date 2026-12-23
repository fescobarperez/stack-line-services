package com.erp_maya.audit.filter;

import com.erp_maya.audit.service.AgentAuditStore;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.security.authentication.Authentication;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentAuditFilterTest {

    public record Recibo(Long id, String receiptNumber, String clientName) {}

    public record Movimiento(Long id, String productName) {}

    /** Guarda en memoria lo que se habría escrito en audit_log. */
    static final class Registro extends AgentAuditStore {
        final List<Entry> filas = new ArrayList<>();
        boolean falla;

        Registro() {
            super(null);
        }

        @Override
        public void record(Entry e) {
            if (falla) throw new IllegalStateException("base caída");
            filas.add(e);
        }
    }

    private static Map<String, Object> usuario() {
        Map<String, Object> a = new HashMap<>();
        a.put("userId", 7L);
        a.put("companyId", 3L);
        return a;
    }

    private static AgentAuditStore.Entry entrada(String metodo, String path, int status, String kind,
                                                 boolean cabecera, Object cuerpo) {
        return AgentAuditFilter.entrada(metodo, path, status, usuario(), kind, cabecera, "42", null, cuerpo, "10.0.0.5");
    }

    @Test
    void anotaUnCobroHechoPorTinoConElUsuarioYLaConversacion() {
        AgentAuditStore.Entry e = AgentAuditFilter.entrada("POST", "/api/payments", 201, usuario(), null, true,
                "42", "cxc.registrar_cobro", new Recibo(9L, "A-000015", "Juan"), "10.0.0.5");

        assertNotNull(e);
        assertEquals(3L, e.companyId());
        assertEquals(7L, e.userId());
        assertEquals("cxc", e.module());
        assertEquals("crear", e.action());
        assertEquals("info", e.severity());
        assertEquals("Creó en Cuentas por Cobrar vía TINO (POST /api/payments)", e.description());
        assertEquals("A-000015", e.entityRef());
        assertEquals("42", e.conversation());
        assertEquals("cxc.registrar_cobro", e.tool());
    }

    @Test
    void elAsistenteYElPersonalPorWhatsappCuentanComoTinoAunqueFalteLaCabecera() {
        assertNotNull(entrada("POST", "/api/clients", 201, "service", false, null));
        assertNotNull(entrada("POST", "/api/clients", 201, "whatsapp_staff", false, null));
        assertNull(entrada("POST", "/api/clients", 201, null, false, null), "lo hecho a mano no es vía TINO");
    }

    @Test
    void soloEscriturasQueSalieronBien() {
        assertNull(entrada("GET", "/api/payments", 200, null, true, null));
        assertNull(entrada("POST", "/api/payments", 409, null, true, null));
        assertNull(entrada("POST", "/api/payments", 403, null, true, null));
    }

    @Test
    void lasConsultasPorPostYLaInfraestructuraNoSeAnotan() {
        assertNull(entrada("POST", "/api/quotes/preview", 200, null, true, null));
        assertNull(entrada("POST", "/api/purchase-invoices/register/preview", 200, null, true, null));
        assertNull(entrada("POST", "/api/agent/attachments", 201, null, true, null));
        assertNull(entrada("POST", "/api/auth/service-token", 200, "service", true, null));
        assertNull(entrada("POST", "/api/audit-log", 201, null, true, null));
    }

    @Test
    void sobreUnRegistroEsEdicionYBorrarEsAviso() {
        AgentAuditStore.Entry editar = entrada("PUT", "/api/clients/5", 200, null, true, null);
        assertEquals("editar", editar.action());
        assertTrue(editar.description().startsWith("Modificó en "));

        AgentAuditStore.Entry borrar = entrada("DELETE", "/api/clients/5", 204, null, true, null);
        assertEquals("eliminar", borrar.action());
        assertEquals("warning", borrar.severity());
    }

    @Test
    void laReferenciaEsElNumeroDelDocumentoOElId() {
        assertEquals("A-1", AgentAuditFilter.referencia(new Recibo(1L, "A-1", "x")));
        assertEquals("#4", AgentAuditFilter.referencia(new Movimiento(4L, "Tabla")));
        assertEquals("#4", AgentAuditFilter.referencia(List.of(new Movimiento(4L, "Tabla"), new Movimiento(5L, "x"))));
        assertEquals("TR-9", AgentAuditFilter.referencia(Map.of("id", 2, "docNumber", "TR-9")));
        assertNull(AgentAuditFilter.referencia("texto"));
        assertNull(AgentAuditFilter.referencia(null));
    }

    @Test
    void loQueUnSuperiorAutorizoLlevaLaSolicitud() {
        AgentAuditStore.Entry e = AgentAuditFilter.entrada("POST", "/api/payments", 201, usuario(), null, true,
                "42", "cxc.registrar_cobro", " 17 ", null, "10.0.0.5");
        assertTrue(e.description().endsWith("· autorizada en la solicitud #17"), e.description());
        AgentAuditStore.Entry basura = AgentAuditFilter.entrada("POST", "/api/payments", 201, usuario(), null, true,
                "42", "cxc.registrar_cobro", "abc", null, "10.0.0.5");
        assertTrue(!basura.description().contains("solicitud"), "una cabecera que no es número no se anota");
    }

    @Test
    void pedirYRetirarUnaAutorizacionSeDistinguen() {
        AgentAuditStore.Entry pedir = entrada("POST", "/api/authorizations", 201, null, true, Map.of("id", 3));
        assertEquals("authorizations", pedir.module());
        assertEquals("solicitar", pedir.action());
        assertEquals("Pidió una autorización vía TINO (POST /api/authorizations)", pedir.description());
        assertEquals("#3", pedir.entityRef());

        AgentAuditStore.Entry retirar = entrada("POST", "/api/authorizations/3/cancel", 200, null, true, Map.of("id", 3));
        assertEquals("retirar", retirar.action());
        assertTrue(retirar.description().startsWith("Retiró una solicitud de autorización vía TINO"), retirar.description());

        assertNull(entrada("POST", "/api/authorizations/evaluate", 200, null, true, null));
    }

    @Test
    void sinConversacionNoInventaUna() {
        AgentAuditStore.Entry e = AgentAuditFilter.entrada("POST", "/api/clients", 201, usuario(), "service", false,
                "0", " ", null, null);
        assertNull(e.conversation());
        assertNull(e.tool());
    }

    @Test
    void elFiltroAnotaYSiLaBaseFallaLaRespuestaSaleIgual() {
        Registro reg = new Registro();
        AgentAuditFilter f = new AgentAuditFilter(reg);
        MutableHttpRequest<String> req = HttpRequest.POST("/api/payments", "")
                .header("X-Agent-Service", "agents-services")
                .header("X-Conversation-Id", "42");
        req.setUserPrincipal(Authentication.build("7", List.of(), usuario()));

        f.filterResponse(req, HttpResponse.created(new Recibo(1L, "A-1", "Juan")));
        assertEquals(1, reg.filas.size());
        assertEquals("A-1", reg.filas.get(0).entityRef());

        reg.falla = true;
        assertDoesNotThrow(() -> f.filterResponse(req, HttpResponse.created(new Recibo(2L, "A-2", "Juan"))));
    }
}
