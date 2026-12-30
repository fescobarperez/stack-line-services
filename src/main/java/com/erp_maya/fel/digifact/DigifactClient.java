package com.erp_maya.fel.digifact;

import com.erp_maya.fel.service.Dte;
import com.erp_maya.fel.service.DteRules;
import com.erp_maya.fel.service.NitGuatemala;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Cliente REST de Digifact (certificador FEL de Guatemala), según su
 * documentación V2: https://documentacion.digifact.com/gt/api
 *
 * La dirección de cada ambiente viene en las credenciales: se registra en la
 * consola. El token JWT se guarda por credencial y se renueva cuando
 * Digifact responde 401 (la documentación no dice cuánto dura) o, por si
 * acaso, a las {@link #VIDA_MAXIMA_TOKEN}.
 */
@Singleton
public class DigifactClient {

    private static final Logger LOG = LoggerFactory.getLogger(DigifactClient.class);
    private static final Duration VIDA_MAXIMA_TOKEN = Duration.ofHours(8);
    private static final Duration TIEMPO_LLAMADA = Duration.ofSeconds(15);

    // Su catálogo: https://documentacion.digifact.com/gt/guias/catalogo-errores-globales
    private static final String REFERENCIA_REPETIDA = "BUS-003";
    private static final String YA_ANULADO = "ANU-001";
    /** Fallas de Digifact (INT) o de la SAT (GOV), o que lo certificaron y falló la entrega (DIS). */
    private static final Pattern DE_ELLOS = Pattern.compile("^(INT|GOV|DIS)-");
    /** La cuenta, la firma o la cuota: el documento está bien y sale igual cuando se arreglen. */
    private static final Pattern DE_LA_CUENTA = Pattern.compile("^(ACC|FIR|COM)-");
    private static final Pattern UUID_REGISTRADO = Pattern.compile("(?i)UUID\\s+([0-9A-F]{8}(?:-[0-9A-F]{4}){3}-[0-9A-F]{12})");
    private static final Pattern MOTIVO = Pattern.compile("(?s)\\*{3,}\\s*Mensaje\\s*\\*{3,}(.*?)(?:Descripci[oó]n:|$)");
    private static final DateTimeFormatter FECHA_LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss");

    /** Lo necesario para autenticar en el ambiente de `url`. `nitEmisor` es el NIT de la empresa, sin rellenar. */
    public record Credenciales(String url, String nitEmisor, String usuario, String clave) {}

    public record Contribuyente(String nit, String nombre) {}

    /** Un DTE certificado, leído de su XML. Fechas en hora real, no en la de Guatemala. */
    public record Certificado(String autorizacion, String serie, String numero, Instant emitido, Instant certificado,
                              String emisorNit, String emisorNombre, String receptorId, String receptorNombre, BigDecimal total,
                              @Nullable String certificadorNit, @Nullable String certificadorNombre,
                              @Nullable String referencia, String xml) {}

    /**
     * Digifact no respondió o respondió con un error que no es del documento: no se
     * sabe si lo certificó, o se puede volver a intentar igual. El mensaje se puede mostrar.
     */
    public static class DigifactException extends RuntimeException {
        public DigifactException(String mensaje) { super(mensaje); }
        public DigifactException(String mensaje, Throwable causa) { super(mensaje, causa); }
    }

    /** La SAT o Digifact no aceptan el documento como está: hay que corregirlo, no reintentarlo. */
    public static final class RechazadoException extends DigifactException {
        public RechazadoException(String mensaje) { super(mensaje); }
    }

    /** El documento no llegó a certificarse, y es seguro: no hubo conexión, o la cuenta no entró. Se reintenta igual. */
    public static final class NoEnviadoException extends DigifactException {
        public NoEnviadoException(String mensaje) { super(mensaje); }
        public NoEnviadoException(String mensaje, Throwable causa) { super(mensaje, causa); }
    }

    private record Token(String valor, Instant obtenido) {}

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, Token> tokens = new ConcurrentHashMap<>();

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
                + "&TAXID=" + codificar(nit12(c))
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

    // ── Certificar y anular ──────────────────────────────────────────────

    /**
     * Certifica un documento. Si Digifact ya lo había certificado con la misma
     * referencia (se cortó la conexión antes de recibir la respuesta), devuelve ese.
     *
     * @throws RechazadoException si no lo aceptan; cualquier otra {@link DigifactException} se puede reintentar
     */
    public Certificado certificar(Credenciales c, Dte dte) {
        String url = base(c) + "/v2/transform/nuc_json?TAXID=" + codificar(nit12(c)) + "&FORMAT=XML&USERNAME="
                + codificar(usuarioCorto(c.usuario()));
        JsonNode r = leer(exigirRespuesta(postConToken(c, url, Nuc.de(dte)), "certificar"));
        String xml = decodificar(texto(campo(r, "responseData1")));
        if (esUno(campo(r, "code")) && xml != null) return DteXml.leer(xml);

        String error = primeroNoNulo(texto(campo(r, "codeError")), "");
        String detalle = primeroNoNulo(texto(campo(r, "description")), "");
        if (error.equals(REFERENCIA_REPETIDA) || detalle.contains("ya ha sido registrado bajo el UUID")) {
            Matcher m = UUID_REGISTRADO.matcher(detalle);
            if (!m.find()) throw new DigifactException(mensaje(r));
            Certificado previo = consultar(c, m.group(1));
            if (previo.referencia() != null && !previo.referencia().equalsIgnoreCase(dte.referencia())) {
                throw new DigifactException("Digifact devolvió otro documento al buscar la referencia de este.");
            }
            return previo;
        }
        if (esUno(campo(r, "code"))) throw new DigifactException("Digifact aceptó el documento pero no lo devolvió.");
        if (DE_LA_CUENTA.matcher(error).find()) throw new NoEnviadoException(mensaje(r));
        if (DE_ELLOS.matcher(error).find()) throw new DigifactException(mensaje(r));
        throw new RechazadoException(mensaje(r));
    }

    /** Un documento ya certificado, por su número de autorización. */
    public Certificado consultar(Credenciales c, String autorizacion) {
        String xml = decodificar(texto(campo(documento(c, autorizacion, "XML"), "ResponseData1")));
        if (xml == null) throw new DigifactException("Digifact no encontró el documento " + autorizacion + ".");
        return DteXml.leer(xml);
    }

    /** La representación gráfica del certificador. */
    public byte[] pdf(Credenciales c, String autorizacion) {
        String pdf = texto(campo(documento(c, autorizacion, "PDF"), "ResponseData3"));
        if (pdf == null) throw new DigifactException("Digifact no devolvió el PDF del documento.");
        return Base64.getMimeDecoder().decode(pdf);
    }

    private @Nullable JsonNode documento(Credenciales c, String autorizacion, String formato) {
        String url = base(c) + "/GetDocument?AUTHNUMBER=" + codificar(autorizacion) + "&TAXID=" + codificar(nit12(c))
                + "&FORMAT=" + formato + "&USERNAME=" + codificar(usuarioCorto(c.usuario()));
        JsonNode filas = campo(leer(exigirRespuesta(getConToken(c, url), "consultar el documento")), "RESPONSE");
        return filas == null || !filas.isArray() || filas.isEmpty() ? null : filas.get(0);
    }

    /**
     * Anula un documento ante la SAT. Uno que ya estaba anulado cuenta como hecho:
     * es lo que se ve al repetir una anulación cuya respuesta no llegó.
     *
     * @return el documento de anulación firmado; vacío si no lo devolvieron, que no deshace lo anulado
     */
    public Optional<String> anular(Credenciales c, String autorizacion, String receptor, Instant emitido, String motivo) {
        JsonNode r = leer(exigirRespuesta(postConToken(c, base(c) + "/CancelFelGT", Map.of(
                "Taxid", nitDeLaCuenta(c.usuario(), c.nitEmisor()),
                "Autorizacion", autorizacion,
                "IdReceptor", receptor,
                "FechaEmisionDocumentoAnular", FECHA_LOCAL.format(emitido.atZone(DteRules.GUATEMALA)),
                "MotivoAnulacion", motivo,
                "Username", usuarioCorto(c.usuario()))), "anular"));
        if (!esUno(primeroNoNulo(campo(r, "Codigo"), campo(r, "code"))) && !YA_ANULADO.equals(texto(campo(r, "codeError")))) {
            throw new RechazadoException(mensaje(r));
        }
        String xml = null;
        try {
            xml = decodificar(texto(campo(r, "ResponseDATA1")));
        } catch (IllegalArgumentException e) {
            // Ilegible: se dice abajo, igual que si no viniera.
        }
        if (xml != null && xml.contains("GTAnulacionDocumento")) return Optional.of(xml);
        LOG.warn("El DTE {} quedó anulado, pero Digifact no devolvió su documento de anulación", autorizacion);
        return Optional.empty();
    }

    /**
     * Lo que se le puede decir a una persona. El motivo de la SAT viene dentro de
     * «description», entre «Mensaje» y «Descripción»; lo demás es información técnica.
     */
    static String mensaje(JsonNode r) {
        String detalle = texto(campo(r, "description"));
        if (detalle != null) {
            Matcher m = MOTIVO.matcher(detalle);
            String motivo = m.find() ? m.group(1).trim().replaceAll("^Regla\\s+", "").replaceAll("[;\\s]+$", "").replaceAll("\\s+", " ") : "";
            if (!motivo.isEmpty()) return motivo;
        }
        for (String k : new String[] {"messageGlobal", "Mensaje", "message", "descriptionGlobal"}) {
            String t = texto(campo(r, k));
            if (t != null) return t;
        }
        return "Digifact no dijo por qué.";
    }

    /** El cuerpo de una respuesta HTTP 200; con cualquier otra no se sabe qué pasó con el documento. */
    private String exigirRespuesta(HttpResponse<String> r, String que) {
        if (r.statusCode() / 100 == 2) return r.body();
        throw new DigifactException("Digifact respondió HTTP " + r.statusCode() + " al " + que + detalle(r.body()));
    }

    private static boolean esUno(@Nullable JsonNode n) {
        return n != null && "1".equals(n.asText().trim());
    }

    private static <T> T primeroNoNulo(T a, T b) {
        return a != null ? a : b;
    }

    private static @Nullable String decodificar(@Nullable String base64) {
        return base64 == null ? null : new String(Base64.getMimeDecoder().decode(base64), StandardCharsets.UTF_8);
    }

    // ── Token ────────────────────────────────────────────────────────────

    private HttpResponse<String> getConToken(Credenciales c, String url) {
        return conToken(c, token -> get(url, token));
    }

    private HttpResponse<String> postConToken(Credenciales c, String url, Object cuerpo) {
        String texto;
        try {
            texto = json.writeValueAsString(cuerpo);
        } catch (IOException e) {
            throw new DigifactException("No se pudo armar el documento para Digifact", e);
        }
        return conToken(c, token -> HttpRequest.newBuilder(URI.create(url))
                .timeout(TIEMPO_LLAMADA)
                .header("Authorization", token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(texto, StandardCharsets.UTF_8))
                .build());
    }

    private HttpResponse<String> conToken(Credenciales c, Function<String, HttpRequest> pedido) {
        HttpResponse<String> r = enviar(pedido.apply(token(c)));
        if (r.statusCode() == 401) {
            // Token vencido: uno nuevo y un solo reintento. Un segundo 401 ya
            // no es de vencimiento.
            tokens.remove(llave(c));
            r = enviar(pedido.apply(token(c)));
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
            throw new NoEnviadoException("Digifact rechazó el usuario o la contraseña (HTTP " + r.statusCode() + ").");
        }
        if (r.statusCode() / 100 != 2) {
            throw new DigifactException("Digifact respondió HTTP " + r.statusCode() + " al autenticar" + detalle(r.body()));
        }
        String valor = texto(campo(leer(r.body()), "token"));
        if (valor == null) throw new DigifactException("Digifact no devolvió un token al autenticar.");
        tokens.put(llave, new Token(valor, Instant.now()));
        return valor;
    }

    /** Digifact pide el usuario como GT.<NIT a 12>.<usuario>. */
    static String usuarioCompleto(Credenciales c) {
        return "GT." + nit12(c) + "." + usuarioCorto(c.usuario());
    }

    private static String nit12(Credenciales c) {
        return NitGuatemala.rellenar12(nitDeLaCuenta(c.usuario(), c.nitEmisor()));
    }

    /**
     * El NIT dueño de la cuenta: el de la empresa, salvo que el usuario ya traiga el suyo. En pruebas Digifact da
     * cuentas de un NIT genérico, y pedir con otro es no tener permiso.
     */
    public static @Nullable String nitDeLaCuenta(@Nullable String usuario, @Nullable String nitEmpresa) {
        String[] partes = partes(usuario);
        return partes == null ? nitEmpresa : NitGuatemala.normalizar(partes[1]).replaceFirst("^0+(?=.)", "");
    }

    /** El parámetro USERNAME lleva solo el usuario, sin el prefijo GT.<NIT>. */
    static String usuarioCorto(String usuario) {
        String[] partes = partes(usuario);
        return partes == null ? usuario.trim() : partes[2];
    }

    /** GT, NIT y usuario, si viene completo (hay quien copia el texto del correo de credenciales); si no, null. */
    private static @Nullable String[] partes(@Nullable String usuario) {
        String[] p = usuario == null ? new String[0] : usuario.trim().split("\\.", 3);
        return p.length == 3 && p[0].equalsIgnoreCase("GT") ? p : null;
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

    private static String base(Credenciales c) {
        return c.url().endsWith("/") ? c.url().substring(0, c.url().length() - 1) : c.url();
    }

    private static String llave(Credenciales c) {
        // La clave entra con su hash: si alguien la cambia, el token viejo no se reutiliza.
        return base(c) + "|" + c.nitEmisor() + "|" + c.usuario() + "|" + c.clave().hashCode();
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
        } catch (ConnectException | HttpConnectTimeoutException e) {
            LOG.warn("No hay conexión con Digifact: {}", e.toString());
            throw new NoEnviadoException("No se pudo conectar con Digifact. Intenta de nuevo en unos minutos.", e);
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
}
