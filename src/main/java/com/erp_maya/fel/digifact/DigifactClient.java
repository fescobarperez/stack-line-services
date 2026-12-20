package com.erp_maya.fel.digifact;

import com.erp_maya.fel.service.NitGuatemala;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micronaut.context.annotation.Value;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Cliente REST de Digifact (certificador FEL de Guatemala), según su
 * documentación V2: https://documentacion.digifact.com/gt/api
 *
 * Por ahora solo autentica y consulta NIT; la certificación sigue simulada en
 * FelService. El token JWT se guarda por credencial y se renueva cuando
 * Digifact responde 401 (la documentación no dice cuánto dura) o, por si
 * acaso, a las {@link #VIDA_MAXIMA_TOKEN}.
 */
@Singleton
public class DigifactClient {

    private static final Logger LOG = LoggerFactory.getLogger(DigifactClient.class);
    private static final Duration VIDA_MAXIMA_TOKEN = Duration.ofHours(8);
    private static final Duration TIEMPO_LLAMADA = Duration.ofSeconds(15);

    /** Lo necesario para autenticar. `nitEmisor` es el NIT de la empresa, sin rellenar. */
    public record Credenciales(String ambiente, String nitEmisor, String usuario, String clave) {}

    public record Contribuyente(String nit, String nombre) {}

    /** Digifact no respondió o respondió con error. El mensaje se puede mostrar. */
    public static final class DigifactException extends RuntimeException {
        public DigifactException(String mensaje) { super(mensaje); }
        public DigifactException(String mensaje, Throwable causa) { super(mensaje, causa); }
    }

    private record Token(String valor, Instant obtenido) {}

    private final String urlPruebas;
    private final String urlProduccion;
    private final HttpClient http;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

    public DigifactClient(
            @Value("${erp.fel.digifact.test-url:https://testnucgt.digifact.com/api}") String urlPruebas,
            @Value("${erp.fel.digifact.prod-url:https://nucgt.digifact.com/gt.com.apinuc/api}") String urlProduccion) {
        this.urlPruebas = sinDiagonalFinal(urlPruebas);
        this.urlProduccion = sinDiagonalFinal(urlProduccion);
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    }

    /** Autentica con un token nuevo y lo descarta. Lanza DigifactException si falla. */
    public void probar(Credenciales c) {
        tokens.remove(llave(c));
        token(c);
    }

    /**
     * Nombre o razón social que la SAT tiene para un NIT. Vacío si la SAT no
     * lo tiene. El NIT debe venir ya validado.
     */
    public Optional<Contribuyente> consultarNit(Credenciales c, String nit) {
        String consultado = NitGuatemala.normalizar(nit);
        String url = base(c) + "/Shared?COUNTRY=GT"
                + "&TAXID=" + codificar(NitGuatemala.rellenar12(c.nitEmisor()))
                + "&DATA1=SHARED_GETINFONITcom"
                + "&DATA2=" + codificar("NIT|" + consultado)
                + "&USERNAME=" + codificar(usuarioCorto(c.usuario()));

        HttpResponse<String> r = getConToken(c, url);
        if (r.statusCode() / 100 != 2) {
            throw new DigifactException("Digifact respondió HTTP " + r.statusCode() + " al consultar el NIT"
                    + detalle(r.body()));
        }
        JsonNode filas = campo(leer(r.body()), "RESPONSE");
        if (filas == null || !filas.isArray() || filas.isEmpty()) return Optional.empty();
        JsonNode fila = filas.get(0);
        String nombre = texto(campo(fila, "NOMBRE"));
        if (nombre == null) return Optional.empty();
        String nitRespuesta = texto(campo(fila, "NIT"));
        return Optional.of(new Contribuyente(nitRespuesta != null ? nitRespuesta : consultado, limpiarNombre(nombre)));
    }

    // ── Token ────────────────────────────────────────────────────────────

    private HttpResponse<String> getConToken(Credenciales c, String url) {
        HttpResponse<String> r = enviar(get(url, token(c)));
        if (r.statusCode() == 401) {
            // Token vencido: uno nuevo y un solo reintento. Un segundo 401 ya
            // no es de vencimiento.
            tokens.remove(llave(c));
            r = enviar(get(url, token(c)));
        }
        return r;
    }

    private String token(Credenciales c) {
        String llave = llave(c);
        Token t = tokens.get(llave);
        if (t != null && t.obtenido().plus(VIDA_MAXIMA_TOKEN).isAfter(Instant.now())) return t.valor();

        String cuerpo;
        try {
            cuerpo = json.writeValueAsString(Map.of(
                    "Username", usuarioCompleto(c),
                    "Password", c.clave()));
        } catch (IOException e) {
            throw new DigifactException("No se pudo armar la autenticación de Digifact", e);
        }
        HttpRequest pedido = HttpRequest.newBuilder(URI.create(base(c) + "/login/get_token"))
                .timeout(TIEMPO_LLAMADA)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(cuerpo))
                .build();
        HttpResponse<String> r = enviar(pedido);
        if (r.statusCode() == 401 || r.statusCode() == 403) {
            throw new DigifactException("Digifact rechazó el usuario o la contraseña (HTTP " + r.statusCode() + ")."
                    + " Revisa las credenciales en Configuración → FEL / SAT.");
        }
        if (r.statusCode() / 100 != 2) {
            throw new DigifactException("Digifact respondió HTTP " + r.statusCode() + " al autenticar" + detalle(r.body()));
        }
        String valor = texto(campo(leer(r.body()), "token"));
        if (valor == null) throw new DigifactException("Digifact no devolvió un token al autenticar.");
        tokens.put(llave, new Token(valor, Instant.now()));
        return valor;
    }

    /**
     * Digifact pide el usuario como GT.<NIT a 12>.<usuario>. Si ya viene así
     * (hay quien copia el texto completo del correo de credenciales), se usa
     * tal cual.
     */
    static String usuarioCompleto(Credenciales c) {
        String u = c.usuario().trim();
        if (u.toUpperCase().startsWith("GT.")) return u;
        return "GT." + NitGuatemala.rellenar12(c.nitEmisor()) + "." + u;
    }

    /** El parámetro USERNAME lleva solo el usuario, sin el prefijo GT.<NIT>. */
    static String usuarioCorto(String usuario) {
        String u = usuario.trim();
        if (!u.toUpperCase().startsWith("GT.")) return u;
        return u.substring(u.lastIndexOf('.') + 1);
    }

    /**
     * La SAT guarda a las personas como «APELLIDO1,APELLIDO2,DE CASADA,NOMBRE1,NOMBRE2».
     * Se quitan las comas y los huecos sin reordenar: el orden lo decide la
     * SAT y adivinarlo cambiaría el nombre fiscal.
     */
    static String limpiarNombre(String nombre) {
        if (!nombre.contains(",")) return nombre.trim().replaceAll("\\s+", " ");
        return Arrays.stream(nombre.split(","))
                .map(String::trim)
                .filter(p -> !p.isEmpty())
                .collect(Collectors.joining(" "))
                .replaceAll("\\s+", " ");
    }

    // ── HTTP ─────────────────────────────────────────────────────────────

    private String base(Credenciales c) {
        return "produccion".equals(c.ambiente()) ? urlProduccion : urlPruebas;
    }

    private static String llave(Credenciales c) {
        // La clave entra con su hash: si alguien la cambia, el token viejo no se reutiliza.
        return c.ambiente() + "|" + c.nitEmisor() + "|" + c.usuario() + "|" + c.clave().hashCode();
    }

    private static HttpRequest get(String url, String token) {
        // Sin «Bearer»: los ejemplos de Digifact mandan el JWT crudo.
        return HttpRequest.newBuilder(URI.create(url))
                .timeout(TIEMPO_LLAMADA)
                .header("Authorization", token)
                .GET()
                .build();
    }

    private HttpResponse<String> enviar(HttpRequest pedido) {
        try {
            return http.send(pedido, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        } catch (IOException e) {
            LOG.warn("Digifact no respondió: {}", e.toString());
            throw new DigifactException("No se pudo conectar con Digifact. Intenta de nuevo en unos minutos.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new DigifactException("La consulta a Digifact se interrumpió.", e);
        }
    }

    private JsonNode leer(String cuerpo) {
        try {
            return json.readTree(cuerpo == null || cuerpo.isBlank() ? "{}" : cuerpo);
        } catch (IOException e) {
            throw new DigifactException("Digifact devolvió una respuesta que no es JSON.", e);
        }
    }

    /** Campo de un objeto sin distinguir mayúsculas: la documentación mezcla `token` y `RESPONSE`. */
    private static JsonNode campo(JsonNode nodo, String nombre) {
        if (nodo == null || !nodo.isObject()) return null;
        for (Iterator<Map.Entry<String, JsonNode>> it = nodo.fields(); it.hasNext(); ) {
            Map.Entry<String, JsonNode> e = it.next();
            if (e.getKey().equalsIgnoreCase(nombre)) return e.getValue();
        }
        return null;
    }

    private static String texto(JsonNode nodo) {
        if (nodo == null || nodo.isNull()) return null;
        String t = nodo.asText().trim();
        return t.isEmpty() ? null : t;
    }

    /** El mensaje de error de Digifact, si lo trae, para no mostrar solo un número. */
    private String detalle(String cuerpo) {
        try {
            JsonNode n = leer(cuerpo);
            for (String k : new String[] {"messageGlobal", "message", "Mensaje", "description"}) {
                String t = texto(campo(n, k));
                if (t != null) return ": " + t;
            }
        } catch (DigifactException ignorado) {
            // Cuerpo que no es JSON: basta con el código HTTP.
        }
        return ".";
    }

    private static String codificar(String valor) {
        return URLEncoder.encode(valor, StandardCharsets.UTF_8);
    }

    private static String sinDiagonalFinal(String url) {
        return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }
}
