package com.erp_maya.fel.digifact;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El cliente contra un Digifact falso en un puerto local, con las formas de
 * petición y respuesta de su documentación V2. Ninguna llamada sale de la máquina.
 */
class DigifactClientTest {

    private HttpServer servidor;
    private final DigifactClient cliente = new DigifactClient();
    private DigifactClient.Credenciales cred;
    private final List<String> logins = new ArrayList<>();
    private final List<String> consultas = new ArrayList<>();
    private final List<String> autorizaciones = new ArrayList<>();
    private final AtomicInteger tokensEmitidos = new AtomicInteger();
    /** Cuántas consultas responder con 401 antes de aceptar (token vencido). */
    private final AtomicInteger rechazarConsultas = new AtomicInteger();
    private volatile int estadoLogin = 200;
    private volatile String respuestaConsulta =
            "{\"RESPONSE\":[{\"NIT\":\"44653948\",\"NOMBRE\":\"Empresa Ejemplo S.A.\"}]}";

    @BeforeEach
    void arrancar() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.createContext("/api/login/get_token", this::login);
        servidor.createContext("/api/Shared", this::shared);
        servidor.start();
        String base = "http://127.0.0.1:" + servidor.getAddress().getPort() + "/api";
        // Con diagonal al final, como la puede escribir alguien en la consola.
        cred = new DigifactClient.Credenciales(base + "/", "4465394-8", "USER_TEST", "clave-secreta");
    }

    @AfterEach
    void detener() {
        servidor.stop(0);
    }

    @Test
    void autenticaConElUsuarioCompuestoYConsultaElNit() {
        Optional<DigifactClient.Contribuyente> r = cliente.consultarNit(cred, "44653948");

        assertEquals("Empresa Ejemplo S.A.", r.orElseThrow().nombre());
        assertEquals(1, logins.size());
        assertTrue(logins.get(0).contains("\"Username\":\"GT.000044653948.USER_TEST\""), logins.get(0));
        assertTrue(logins.get(0).contains("\"Password\":\"clave-secreta\""));

        String q = consultas.get(0);
        assertTrue(q.contains("COUNTRY=GT"), q);
        assertTrue(q.contains("TAXID=000044653948"), q);
        assertTrue(q.contains("DATA1=SHARED_GETINFONITcom"), q);
        assertTrue(q.contains("DATA2=NIT|44653948"), q);
        assertTrue(q.contains("USERNAME=USER_TEST"), q);
        // JWT crudo, sin «Bearer», como en los ejemplos de Digifact.
        assertEquals("token-1", autorizaciones.get(0));
    }

    @Test
    void reutilizaElTokenEntreConsultas() {
        cliente.consultarNit(cred, "44653948");
        cliente.consultarNit(cred, "44653948");
        assertEquals(1, logins.size());
        assertEquals(2, consultas.size());
    }

    @Test
    void conTokenVencidoPideOtroYReintentaUnaVez() {
        cliente.consultarNit(cred, "44653948");
        rechazarConsultas.set(1);

        Optional<DigifactClient.Contribuyente> r = cliente.consultarNit(cred, "44653948");

        assertTrue(r.isPresent());
        assertEquals(2, logins.size());
        assertEquals("token-2", autorizaciones.get(autorizaciones.size() - 1));
    }

    @Test
    void sinFilasEsQueLaSatNoLoTiene() {
        respuestaConsulta = "{\"RESPONSE\":[]}";
        assertTrue(cliente.consultarNit(cred, "44653948").isEmpty());
        respuestaConsulta = "{\"RESPONSE\":[{\"NIT\":\"44653948\",\"NOMBRE\":\"\"}]}";
        assertTrue(cliente.consultarNit(cred, "44653948").isEmpty());
    }

    @Test
    void elNombreDeUnaPersonaPierdeLasComasSinReordenarse() {
        respuestaConsulta = "{\"RESPONSE\":[{\"NIT\":\"576937K\",\"NOMBRE\":\"PEREZ,LOPEZ,,JUAN,CARLOS\"}]}";
        assertEquals("PEREZ LOPEZ JUAN CARLOS", cliente.consultarNit(cred, "576937-K").orElseThrow().nombre());
    }

    @Test
    void credencialesMalasDicenQueRevisarlas() {
        estadoLogin = 401;
        DigifactClient.DigifactException e = assertThrows(DigifactClient.DigifactException.class,
                () -> cliente.probar(cred));
        assertTrue(e.getMessage().contains("usuario o la contraseña"), e.getMessage());
    }

    @Test
    void unUsuarioQueYaVieneCompletoSeRespeta() {
        DigifactClient.Credenciales completo = new DigifactClient.Credenciales(
                cred.url(), "4465394-8", "GT.000044653948.USER_TEST", "clave-secreta");
        cliente.consultarNit(completo, "44653948");
        assertTrue(logins.get(0).contains("\"Username\":\"GT.000044653948.USER_TEST\""));
        assertTrue(consultas.get(0).contains("USERNAME=USER_TEST"), consultas.get(0));
    }

    @Test
    void laCuentaDeUnNitGenericoConsultaConEseNit() {
        // Así son las cuentas de pruebas: el NIT es de Digifact, no de la empresa.
        cliente.consultarNit(new DigifactClient.Credenciales(
                cred.url(), "4465394-8", "GT.000005888492.USER_TEST", "clave-secreta"), "44653948");
        assertTrue(logins.get(0).contains("\"Username\":\"GT.000005888492.USER_TEST\""), logins.get(0));
        assertTrue(consultas.get(0).contains("TAXID=000005888492"), consultas.get(0));
        assertTrue(consultas.get(0).contains("USERNAME=USER_TEST"), consultas.get(0));
    }

    @Test
    void sinServidorAvisaQueNoHayConexion() {
        servidor.stop(0);
        DigifactClient.DigifactException e = assertThrows(DigifactClient.DigifactException.class,
                () -> cliente.consultarNit(cred, "44653948"));
        assertTrue(e.getMessage().contains("No se pudo conectar"), e.getMessage());
    }

    // ── Digifact falso ───────────────────────────────────────────────────

    private void login(HttpExchange ex) throws IOException {
        logins.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if (estadoLogin != 200) {
            responder(ex, estadoLogin, "{\"code\":401,\"codeError\":\"ACC-002\"}");
            return;
        }
        responder(ex, 200, "{\"token\":\"token-" + tokensEmitidos.incrementAndGet() + "\"}");
    }

    private void shared(HttpExchange ex) throws IOException {
        consultas.add(URLDecoder.decode(ex.getRequestURI().getRawQuery(), StandardCharsets.UTF_8));
        autorizaciones.add(ex.getRequestHeaders().getFirst("Authorization"));
        if (rechazarConsultas.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
            responder(ex, 401, "{\"codeError\":\"ACC-002\"}");
            return;
        }
        responder(ex, 200, respuestaConsulta);
    }

    private static void responder(HttpExchange ex, int estado, String cuerpo) throws IOException {
        byte[] bytes = cuerpo.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(estado, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }
}
