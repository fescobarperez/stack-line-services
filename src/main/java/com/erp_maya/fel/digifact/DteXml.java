package com.erp_maya.fel.digifact;

import com.erp_maya.fel.service.DteRules;
import io.micronaut.core.annotation.Nullable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;

/** Lee el XML certificado de la SAT: es el documento legal, y de él sale todo lo que se guarda. */
final class DteXml {

    private DteXml() {}

    static DigifactClient.Certificado leer(String xml) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(true);
            // Viene de fuera: sin DTD ni entidades externas.
            f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            Document d = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));

            Element autorizacion = uno(d, "NumeroAutorizacion");
            Element emisor = uno(d, "Emisor");
            Element receptor = uno(d, "Receptor");
            if (autorizacion == null || emisor == null || receptor == null) {
                throw new DigifactClient.DigifactException("Digifact devolvió un documento sin su número de autorización.");
            }
            return new DigifactClient.Certificado(
                    autorizacion.getTextContent().trim().toUpperCase(), autorizacion.getAttribute("Serie"), autorizacion.getAttribute("Numero"),
                    instante(uno(d, "DatosGenerales").getAttribute("FechaHoraEmision")), instante(texto(d, "FechaHoraCertificacion")),
                    emisor.getAttribute("NITEmisor"), emisor.getAttribute("NombreEmisor"),
                    receptor.getAttribute("IDReceptor"), receptor.getAttribute("NombreReceptor"),
                    new BigDecimal(texto(d, "GranTotal")),
                    texto(d, "NITCertificador"), texto(d, "NombreCertificador"), texto(d, "REFERENCIA_INTERNA"), xml);
        } catch (DigifactClient.DigifactException e) {
            throw e;
        } catch (Exception e) {
            throw new DigifactClient.DigifactException("No se pudo leer el documento que devolvió Digifact.", e);
        }
    }

    /** La SAT escribe la hora de Guatemala, con su desfase o sin él. */
    static Instant instante(String fecha) {
        return fecha.matches(".*([+-]\\d{2}:\\d{2}|Z)$") ? OffsetDateTime.parse(fecha).toInstant()
                : LocalDateTime.parse(fecha).atZone(DteRules.GUATEMALA).toInstant();
    }

    private static @Nullable Element uno(Document d, String nombre) {
        NodeList n = d.getElementsByTagNameNS("*", nombre);
        return n.getLength() == 0 ? null : (Element) n.item(0);
    }

    private static @Nullable String texto(Document d, String nombre) {
        Element e = uno(d, nombre);
        return e == null ? null : e.getTextContent().trim();
    }
}
