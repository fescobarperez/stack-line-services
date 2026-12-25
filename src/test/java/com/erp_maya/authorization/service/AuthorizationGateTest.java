package com.erp_maya.authorization.service;

import com.erp_maya.authorization.dto.AuthorizationDtos;
import com.erp_maya.authorization.repository.AuthorizationRepositories.Requests;
import com.erp_maya.common.TenantContext;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Una autorización vale para lo que se aprobó y una sola vez. */
class AuthorizationGateTest {

    private static final String PROYECTO = "{\"projectId\": 4}";

    private String tipo = "project_overrun";
    private String estado = "approved";
    private String detalle = PROYECTO;
    private Long sucursal;
    private String usadaEn;
    /** Lo que se guardó al gastarla. */
    private String gastadaEn;
    private int filas = 1;

    @Test
    void siLaReglaNoLaPideNoSeGasta() {
        assertNull(exigir("100", "80", 5L));
        assertNull(gastadaEn);
    }

    @Test
    void sinAutorizacionDiceQuienLaPuedeDar() {
        assertEquals("Lo autoriza Gerente", falla("100", "95", null));
    }

    @Test
    void siCubreLaOperacionLaGastaEnSuDocumento() {
        assertEquals(5L, exigir("200", "120", 5L));
        assertEquals("PRY-4", gastadaEn);
    }

    @Test
    void perdonaElRedondeoDelNavegadorYNoMas() {
        assertEquals(5L, exigir("200.01", "120.001", 5L));
        gastadaEn = null;
        assertEquals("La autorización 5 se aprobó por Q 200.00 y esto suma Q 200.50: pide una nueva.", falla("200.50", "120", 5L));
        assertEquals("La autorización 5 se aprobó hasta 120.0 % y ahora llegaría a 121.0 %: pide una nueva.", falla("200", "121", 5L));
        assertNull(gastadaEn, "la que no cubre no se gasta");
    }

    @Test
    void tieneQueSerDeEsaOperacion() {
        String otra = "La autorización 5 es de otra operación: pide una nueva.";
        tipo = "pos_discount";
        assertEquals(otra, falla("200", "120", 5L));
        tipo = "project_overrun";
        for (String d : new String[]{"{\"projectId\": 9}", "{}", "[1]", "roto", null}) {
            detalle = d;
            assertEquals(otra, falla("200", "120", 5L), "detalle " + d);
        }
        detalle = PROYECTO;
        sucursal = 3L;
        assertEquals(otra, falla("200", "120", 5L), "se pidió en otra sucursal");
        sucursal = 1L;
        assertEquals(5L, exigir("200", "120", 5L));
    }

    @Test
    void sinAprobarOYaUsadaNoSirve() {
        estado = "pending";
        assertEquals("La autorización 5 no está aprobada: pide una nueva.", falla("200", "120", 5L));
        estado = "approved";
        usadaEn = "PRY-4";
        assertEquals("La autorización 5 ya se usó en PRY-4: pide una nueva.", falla("200", "120", 5L));
        usadaEn = null;
        filas = 0;   // otra venta la gastó entre que se leyó y se marcó
        assertEquals("La autorización 5 ya se usó: pide una nueva.", falla("200", "120", 5L));
    }

    @Test
    void masAllaDelTopeDeLaColumnaMandaElMonto() {
        assertEquals(new BigDecimal("999.999"), AuthorizationService.guardable(new BigDecimal("1500")));
        assertNull(AuthorizationService.guardable(null));
    }

    private Long exigir(String monto, String pct, Long auth) {
        return compuerta().exigir(new AuthorizationGate.Operacion("project_overrun", new BigDecimal(monto), "GTQ",
                new BigDecimal(pct), 1L, "projectId", 4L, "PRY-4"), auth, nivel -> "Lo autoriza " + nivel);
    }

    private String falla(String monto, String pct, Long auth) {
        return assertThrows(IllegalStateException.class, () -> exigir(monto, pct, auth)).getMessage();
    }

    private AuthorizationGate compuerta() {
        AuthorizationService motor = new AuthorizationService(null, null, null, null, null, null, null, null, null, null) {
            @Override public AuthorizationDtos.EvaluateResponse evaluate(AuthorizationDtos.EvaluateRequest r) {
                return new AuthorizationDtos.EvaluateResponse(r.percent().compareTo(new BigDecimal("90")) > 0,
                        1L, 2L, "Gerente", (short) 2, "both", "");
            }

            @Override public AuthorizationDtos.Response get(Long id) {
                return new AuthorizationDtos.Response(id, tipo, null, null, null, null, sucursal, null,
                        new BigDecimal("200.00"), "GTQ", new BigDecimal("120.000"), detalle, estado, null, null, null, null,
                        null, null, null, usadaEn == null ? null : Instant.EPOCH, usadaEn);
            }
        };
        Requests solicitudes = (Requests) Proxy.newProxyInstance(Requests.class.getClassLoader(), new Class<?>[]{Requests.class},
                (p, m, a) -> {
                    assertEquals("updateUsada", m.getName());
                    if (filas > 0) gastadaEn = (String) a[3];
                    return filas;
                });
        return new AuthorizationGate(motor, solicitudes, ObjectMapper.getDefault(), new TenantContext() {
            @Override public Long getCompanyId() { return 7L; }
        });
    }
}
