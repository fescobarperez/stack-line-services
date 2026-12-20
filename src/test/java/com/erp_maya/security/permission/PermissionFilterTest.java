package com.erp_maya.security.permission;

import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.HttpStatus;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.security.authentication.Authentication;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionFilterTest {

    /** El modo fijo, sin base de datos. */
    static final class ModoFijo extends PermissionModeService {
        final PermissionMode modo;

        ModoFijo(PermissionMode modo) {
            super(null, null, "audit");
            this.modo = modo;
        }

        @Override
        public PermissionMode mode(Long companyId) {
            return modo;
        }
    }

    record Anotada(Long companyId, Long roleId, String method, String rule, boolean viaAgent, boolean enforced) {}

    /** Guarda en memoria lo que se habría escrito en permission_denials. */
    static final class Registro extends PermissionDenialStore {
        final List<Anotada> filas = new ArrayList<>();
        boolean falla;

        Registro() {
            super(null);
        }

        @Override
        public void record(Long companyId, Long roleId, Long userId, String method, Requirement r,
                           String path, boolean viaAgent, boolean enforced) {
            if (falla) throw new IllegalStateException("base caída");
            filas.add(new Anotada(companyId, roleId, method, r.rule(), viaAgent, enforced));
        }
    }

    private static final List<String> CAJERO = List.of("pos|ver", "pos|crear", "billing|ver", "clients|ver");

    private static MutableHttpRequest<String> pedido(String metodo, String path, List<String> permisos, String kind) {
        Map<String, Object> attrs = new HashMap<>();
        attrs.put("userId", 7L);
        attrs.put("companyId", 1L);
        attrs.put("roleId", 3L);
        attrs.put("permissions", permisos);
        if (kind != null) attrs.put("kind", kind);
        MutableHttpRequest<String> req = metodo.equals("GET") ? HttpRequest.GET(path) : HttpRequest.POST(path, "");
        req.setUserPrincipal(Authentication.build("7", List.of(), attrs));
        return req;
    }

    @Test
    void enAuditoriaDejaPasarYAnota() {
        Registro reg = new Registro();
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.AUDIT), reg);

        assertNull(f.filterRequest(pedido("POST", "/api/sales/9/void", CAJERO, null)));
        assertEquals(List.of(new Anotada(1L, 3L, "POST", "POST /api/sales/*/void", false, false)), reg.filas);
    }

    @Test
    void alAplicarRespondeForbiddenConLoQueFalta() {
        Registro reg = new Registro();
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.ENFORCE), reg);

        HttpResponse<PermissionFilter.PermissionError> r = f.filterRequest(pedido("POST", "/api/sales/9/void", CAJERO, null));
        assertNotNull(r);
        assertEquals(HttpStatus.FORBIDDEN, r.getStatus());
        PermissionFilter.PermissionError e = r.body();
        assertEquals("PERMISSION_DENIED", e.code());
        assertEquals(List.of("billing|eliminar"), e.required());
        assertTrue(e.message().contains("Facturación"));
        assertTrue(reg.filas.get(0).enforced());
    }

    @Test
    void loPermitidoPasaSinAnotar() {
        Registro reg = new Registro();
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.ENFORCE), reg);

        assertNull(f.filterRequest(pedido("POST", "/api/sales", CAJERO, null)));
        assertNull(f.filterRequest(pedido("GET", "/api/products", List.of(), null)));
        assertTrue(reg.filas.isEmpty());
    }

    @Test
    void laConsolaQuedaFuera() {
        Registro reg = new Registro();
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.ENFORCE), reg);

        assertNull(f.filterRequest(pedido("POST", "/api/sales/9/void", List.of(), "platform")));
        assertTrue(reg.filas.isEmpty());
    }

    @Test
    void elAsistenteConClientesSeRevisaConSuRol() {
        Registro reg = new Registro();
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.ENFORCE), reg);
        List<String> rol = List.of("quotes|ver", "quotes|crear", "clients|ver");

        assertNull(f.filterRequest(pedido("POST", "/api/quotes", rol, PermissionFilter.KIND_SERVICIO)));
        HttpResponse<PermissionFilter.PermissionError> r =
                f.filterRequest(pedido("POST", "/api/sales/9/void", rol, PermissionFilter.KIND_SERVICIO));
        assertNotNull(r);
        assertEquals("PERMISSION_DENIED", r.body().code());
        // Aunque no traiga la cabecera, lo que hace el asistente es TINO.
        assertTrue(reg.filas.get(0).viaAgent());
    }

    @Test
    void loQueHaceTinoSeMarcaComoViaAgente() {
        Registro reg = new Registro();
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.AUDIT), reg);

        MutableHttpRequest<String> req = pedido("POST", "/api/purchase-invoices/register", CAJERO, null);
        req.header(PermissionFilter.CABECERA_AGENTE, "agents-services");
        f.filterRequest(req);
        // El personal por WhatsApp también es TINO, aunque no traiga la cabecera.
        f.filterRequest(pedido("POST", "/api/users", CAJERO, PermissionFilter.KIND_PERSONAL_WHATSAPP));

        assertTrue(reg.filas.get(0).viaAgent());
        assertTrue(reg.filas.get(1).viaAgent());
    }

    @Test
    void unaRutaSinReglaSeNiegaAlAplicar() {
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.ENFORCE), new Registro()) {
            @Override
            protected boolean existeRuta(HttpRequest<?> request) {
                return true;
            }
        };

        HttpResponse<PermissionFilter.PermissionError> r = f.filterRequest(pedido("GET", "/api/nada", CAJERO, null));
        assertNotNull(r);
        assertEquals("PERMISSION_UNMAPPED", r.body().code());
        assertNull(f.filterRequest(pedido("GET", "/api/nada", List.of("*"), null)));
    }

    @Test
    void unaRutaQueNoExisteSigueAlNotFoundSinAnotar() {
        Registro reg = new Registro();
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.ENFORCE), reg);

        assertNull(f.filterRequest(pedido("GET", "/api/payroll/employees", CAJERO, null)));
        assertTrue(reg.filas.isEmpty());
    }

    @Test
    void siElRegistroFallaLaAuditoriaNoCortaLaOperacion() {
        Registro reg = new Registro();
        reg.falla = true;
        PermissionFilter f = new PermissionFilter(new ModoFijo(PermissionMode.AUDIT), reg);

        assertNull(f.filterRequest(pedido("POST", "/api/sales/9/void", CAJERO, null)));
    }

    @Test
    void elModoSeLeeEnEspanolOIngles() {
        assertEquals(PermissionMode.AUDIT, PermissionMode.parse("auditar"));
        assertEquals(PermissionMode.ENFORCE, PermissionMode.parse(" Enforce "));
        assertNull(PermissionMode.parse(""));
        try {
            PermissionMode.parse("bloquear");
            throw new AssertionError("debió fallar");
        } catch (IllegalArgumentException esperado) {
            assertTrue(esperado.getMessage().contains("bloquear"));
        }
    }
}
