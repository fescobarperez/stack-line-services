package com.erp_maya.fel.digifact;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Un Digifact en un puerto local, con las formas de respuesta que dio el de pruebas el 29/12/2026. Lleva
 * cuenta de lo que certificó: es donde se ve si una venta terminó con una factura, con ninguna o con dos.
 */
public final class DigifactDePrueba implements AutoCloseable {

    /** Qué hace con lo siguiente que reciba. */
    public enum Modo {
        NORMAL,
        /** Certifica y corta la conexión antes de contestar. */
        CORTA_DESPUES,
        /** Corta la conexión sin certificar. */
        CORTA_ANTES,
        /** La SAT no está disponible: contesta que no pudo. */
        SAT_CAIDA,
        /** La SAT rechaza el documento por un dato. */
        RECHAZA
    }

    public record Documento(String uuid, String referencia, JsonNode nuc, String xml) {}

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId GT = ZoneId.of("America/Guatemala");

    private final HttpServer servidor;
    private final Map<String, Documento> porReferencia = Collections.synchronizedMap(new LinkedHashMap<>());
    public final List<JsonNode> recibidos = new CopyOnWriteArrayList<>();
    public final List<JsonNode> anulaciones = new CopyOnWriteArrayList<>();
    public final List<String> anulados = new CopyOnWriteArrayList<>();
    public volatile Modo modo = Modo.NORMAL;
    public volatile boolean anula = true;
    /** Lo que devuelve como documento de anulación, si no es el normal. */
    public volatile String acuse;
    public volatile long demoraMs;

    public DigifactDePrueba() throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        servidor.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        servidor.createContext("/api/login/get_token", x -> responder(x, "{\"token\":\"t\"}"));
        servidor.createContext("/api/v2/transform/nuc_json", this::certificar);
        servidor.createContext("/api/GetDocument", this::documento);
        servidor.createContext("/api/CancelFelGT", this::anular);
        servidor.start();
    }

    public String url() {
        return "http://127.0.0.1:" + servidor.getAddress().getPort() + "/api";
    }

    public List<Documento> certificados() {
        return List.copyOf(porReferencia.values());
    }

    @Override
    public void close() {
        servidor.stop(0);
    }

    private void certificar(HttpExchange x) throws IOException {
        JsonNode nuc = JSON.readTree(x.getRequestBody());
        recibidos.add(nuc);
        esperar();
        JsonNode adicionales = nuc.at("/AdditionalDocumentInfo/AdditionalInfo");
        String referencia = adicionales.get(adicionales.size() - 1).get("Code").asText();
        Documento previo = porReferencia.get(referencia);
        if (previo != null) {
            responder(x, error("BUS-003", "REFERFENCIA INTERNA FACT El documento bajo la referencia  " + referencia
                    + " ya ha sido registrado bajo el UUID " + previo.uuid() + ", a  CF, bajo un monto de 100"));
            return;
        }
        switch (modo) {
            case CORTA_ANTES -> x.close();
            case SAT_CAIDA -> responder(x, error("GOV-001", "El servicio de la SAT no está disponible"));
            case RECHAZA -> responder(x, error("PEN-001", "Regla El NIT del receptor está inactivo.; "));
            case CORTA_DESPUES -> {
                nuevo(referencia, nuc);
                x.close();
            }
            case NORMAL -> {
                Documento d = nuevo(referencia, nuc);
                responder(x, JSON.writeValueAsString(Map.of("code", 1, "codeError", "", "authNumber", d.uuid(), "responseData1", b64(d.xml()))));
            }
        }
    }

    private Documento nuevo(String referencia, JsonNode nuc) {
        String uuid = UUID.randomUUID().toString().toUpperCase();
        Documento d = new Documento(uuid, referencia, nuc, xml(uuid, referencia, nuc));
        porReferencia.put(referencia, d);
        return d;
    }

    private void documento(HttpExchange x) throws IOException {
        Map<String, String> q = parametros(x);
        String respuesta = porReferencia.values().stream().filter(d -> d.uuid().equals(q.get("AUTHNUMBER"))).findFirst()
                .map(d -> "{\"RESPONSE\":[{\"ResponseData1\":\"" + ("XML".equals(q.get("FORMAT")) ? b64(d.xml()) : "")
                        + "\",\"ResponseData3\":\"" + ("PDF".equals(q.get("FORMAT")) ? b64("%PDF-1.4 " + d.uuid()) : "") + "\"}]}")
                .orElse("{\"RESPONSE\":[]}");
        responder(x, respuesta);
    }

    private void anular(HttpExchange x) throws IOException {
        JsonNode pedido = JSON.readTree(x.getRequestBody());
        anulaciones.add(pedido);
        String uuid = pedido.get("Autorizacion").asText();
        if (!anula) responder(x, error("PEN-001", "Regla El documento ya no se puede anular.; "));
        else if (anulados.contains(uuid)) responder(x, error("ANU-001", "El documento ya fue anulado"));
        else {
            anulados.add(uuid);
            responder(x, "{\"Codigo\":\"1\",\"Mensaje\":\"Documento ANULADO Exitosamente!\",\"ResponseDATA1\":\""
                    + (acuse != null ? acuse : Base64.getEncoder().encodeToString(anulacion(uuid).getBytes(StandardCharsets.UTF_8))) + "\"}");
        }
    }

    /** El documento de anulación: otro, no el de la factura. */
    public static String anulacion(String uuid) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?><dte:GTAnulacionDocumento xmlns:dte=\"http://www.sat.gob.gt/dte/fel/0.1.0\">"
                + "<dte:DatosGenerales NumeroDocumentoAAnular=\"" + uuid + "\" MotivoAnulacion=\"Devolución\"/></dte:GTAnulacionDocumento>";
    }

    private static String xml(String uuid, String referencia, JsonNode n) {
        String ahora = Instant.now().atZone(GT).toLocalDateTime().truncatedTo(ChronoUnit.SECONDS).toString();
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?><dte:GTDocumento xmlns:dte=\"http://www.sat.gob.gt/dte/fel/0.2.0\"><dte:SAT>"
                + "<dte:DTE><dte:DatosEmision><dte:DatosGenerales Tipo=\"" + n.at("/Header/DocType").asText()
                + "\" FechaHoraEmision=\"" + n.at("/Header/IssuedDateTime").asText().substring(0, 19) + "\"/>"
                + "<dte:Emisor NITEmisor=\"" + n.at("/Seller/TaxID").asText() + "\" NombreEmisor=\"" + n.at("/Seller/Name").asText() + "\"/>"
                + "<dte:Receptor IDReceptor=\"" + n.at("/Buyer/TaxID").asText() + "\" NombreReceptor=\"" + n.at("/Buyer/Name").asText() + "\"/>"
                + "<dte:Totales><dte:GranTotal>" + n.at("/Totals/GrandTotal/InvoiceTotal").asText() + "</dte:GranTotal></dte:Totales></dte:DatosEmision>"
                + "<dte:Certificacion><dte:NITCertificador>77454820</dte:NITCertificador>"
                + "<dte:NombreCertificador>DIGIFACT SERVICIOS, SOCIEDAD ANONIMA</dte:NombreCertificador>"
                + "<dte:NumeroAutorizacion Serie=\"" + uuid.substring(0, 8) + "\" Numero=\"" + Math.abs(uuid.hashCode()) + "\">" + uuid + "</dte:NumeroAutorizacion>"
                + "<dte:FechaHoraCertificacion>" + ahora + "</dte:FechaHoraCertificacion></dte:Certificacion></dte:DTE>"
                + "<dte:Adenda><x:REFERENCIA_INTERNA xmlns:x=\"https://www.digifact.com.gt/dtecomm\">" + referencia
                + "</x:REFERENCIA_INTERNA></dte:Adenda></dte:SAT></dte:GTDocumento>";
    }

    private static String error(String codigo, String mensaje) throws IOException {
        return JSON.writeValueAsString(Map.of("code", 5004, "codeError", codigo, "messageGlobal", "Revise el detalle del mensaje.",
                "description", "[5004] - ****** Mensaje ******\n" + mensaje + "\n\nDescripción: La transformación falló.\nSugerencia:  Verifica.\n",
                "responseData1", ""));
    }

    private void esperar() {
        try {
            Thread.sleep(demoraMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Map<String, String> parametros(HttpExchange x) {
        Map<String, String> q = new LinkedHashMap<>();
        for (String par : x.getRequestURI().getRawQuery().split("&")) {
            String[] kv = par.split("=", 2);
            q.put(kv[0], URLDecoder.decode(kv[1], StandardCharsets.UTF_8));
        }
        return q;
    }

    private static String b64(String s) {
        return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));
    }

    private static void responder(HttpExchange x, String cuerpo) throws IOException {
        byte[] b = cuerpo.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().add("Content-Type", "application/json");
        x.sendResponseHeaders(200, b.length);
        x.getResponseBody().write(b);
        x.close();
    }
}
