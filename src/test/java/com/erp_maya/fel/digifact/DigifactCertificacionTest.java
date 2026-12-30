package com.erp_maya.fel.digifact;

import com.erp_maya.fel.service.Dte;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Certificar y anular contra un Digifact en un puerto local. */
class DigifactCertificacionTest {

    private final DigifactClient cliente = new DigifactClient();
    private DigifactDePrueba digifact;
    private DigifactClient.Credenciales cuenta;

    @BeforeEach
    void arrancar() throws IOException {
        digifact = new DigifactDePrueba();
        cuenta = new DigifactClient.Credenciales(digifact.url(), "77454820", "USER_TEST", "x");
    }

    @AfterEach
    void detener() {
        digifact.close();
    }

    @Test
    void mandaLaFacturaEnElFormatoDeDigifact() {
        DigifactClient.Certificado c = cliente.certificar(cuenta, factura("CF", false, null));

        JsonNode n = digifact.recibidos.getFirst();
        assertEquals("2026-12-29T14:18:59-06:00", n.at("/Header/IssuedDateTime").asText());
        assertEquals("GEN", n.at("/Seller/TaxIDAdditionalInfo/0/Value").asText());
        assertEquals("TipoFrase", n.at("/Seller/AdditionlInfo/0/Name").asText());
        assertEquals("2", n.at("/Seller/AdditionlInfo/1/Value").asText());
        assertEquals("1", n.at("/Seller/AdditionlInfo/1/Data").asText());
        assertEquals("01010", n.at("/Seller/BranchInfo/AddressInfo/City").asText());
        assertEquals("CF", n.at("/Buyer/TaxID").asText());
        assertTrue(n.at("/Buyer/TaxIDType").isMissingNode());
        JsonNode item = n.at("/Items/0");
        assertEquals("Bien", item.get("Type").asText());
        assertEquals("55.000000", item.get("Price").asText());
        assertEquals("10.000000", item.at("/Discounts/Discount/0/Amount").asText());
        assertEquals("89.285714", item.at("/Taxes/Tax/0/TaxableAmount").asText());
        assertEquals("10.714286", item.at("/Taxes/Tax/0/Amount").asText());
        assertTrue(n.at("/Items/1/Discounts").isNull());
        assertEquals("150.000000", n.at("/Totals/GrandTotal/InvoiceTotal").asText());
        assertEquals("16.071429", n.at("/Totals/TotalTaxes/TotalTax/0/Amount").asText());
        JsonNode adenda = n.at("/AdditionalDocumentInfo/AdditionalInfo/0");
        assertEquals("ADENDA", adenda.get("Type").asText());
        assertEquals("VALIDAR", adenda.at("/AditionalInfo/0/Value").asText());

        assertEquals(digifact.certificados().getFirst().uuid(), c.autorizacion());
        assertEquals(c.autorizacion().substring(0, 8), c.serie());
        assertEquals(Instant.parse("2026-12-29T20:18:59Z"), c.emitido(), "la SAT escribe la hora de Guatemala");
        assertEquals("77454820", c.certificadorNit());
        assertEquals(0, c.total().compareTo(new BigDecimal("150")));
    }

    @Test
    void unaNotaDiceQueFacturaModificaYUnDpiSeAvisa() {
        cliente.certificar(cuenta, factura("2987654320101", true,
                new Dte.Origen("B4A8BF48-241F-4DA3-970B-952D612C1D2A", LocalDate.of(2026, 12, 29), "B4A8BF48", "606031267", "Devolución")));
        JsonNode n = digifact.recibidos.getFirst();
        assertEquals("CUI", n.at("/Buyer/TaxIDType").asText());
        JsonNode complemento = n.at("/AdditionalDocumentInfo/AdditionalInfo/0");
        assertEquals("COMPLEMENTO", complemento.get("Type").asText());
        assertEquals("NCRE", complemento.get("Code").asText());
        assertEquals("2026-12-29", complemento.at("/AditionalInfo/1/Value").asText());
        assertEquals("606031267", complemento.at("/AditionalInfo/3/Value").asText());
    }

    @Test
    void siSeCortoLaConexionRepetirDevuelveLaMismaFactura() {
        Dte dte = factura("CF", false, null);
        digifact.modo = DigifactDePrueba.Modo.CORTA_DESPUES;
        DigifactClient.DigifactException e = assertThrows(DigifactClient.DigifactException.class, () -> cliente.certificar(cuenta, dte));
        assertFalse(e instanceof DigifactClient.NoEnviadoException, "pudo quedar certificada");
        assertFalse(e instanceof DigifactClient.RechazadoException);

        digifact.modo = DigifactDePrueba.Modo.NORMAL;
        assertEquals(digifact.certificados().getFirst().uuid(), cliente.certificar(cuenta, dte).autorizacion());
        assertEquals(1, digifact.certificados().size());
    }

    @Test
    void distingueLoQueSeCorrigeDeLoQueSeReintenta() {
        digifact.modo = DigifactDePrueba.Modo.RECHAZA;
        assertEquals("El NIT del receptor está inactivo.", assertThrows(DigifactClient.RechazadoException.class,
                () -> cliente.certificar(cuenta, factura("CF", false, null))).getMessage());

        digifact.modo = DigifactDePrueba.Modo.SAT_CAIDA;
        assertEquals(DigifactClient.DigifactException.class, assertThrows(DigifactClient.DigifactException.class,
                () -> cliente.certificar(cuenta, factura("CF", false, null))).getClass());

        digifact.close();
        assertInstanceOf(DigifactClient.NoEnviadoException.class, assertThrows(DigifactClient.DigifactException.class,
                () -> cliente.certificar(cuenta, factura("CF", false, null))), "sin conexión no salió nada");
    }

    @Test
    void anulaYRepetirNoEsUnError() {
        DigifactClient.Certificado c = cliente.certificar(cuenta, factura("CF", false, null));
        assertEquals(DigifactDePrueba.anulacion(c.autorizacion()),
                cliente.anular(cuenta, c.autorizacion(), "CF", c.emitido(), "Error de cobro").orElseThrow());
        assertTrue(cliente.anular(cuenta, c.autorizacion(), "CF", c.emitido(), "Error de cobro").isEmpty(), "ya no devuelve el documento");
        assertEquals(List.of(c.autorizacion()), digifact.anulados);
        JsonNode p = digifact.anulaciones.getFirst();
        assertEquals("2026-12-29T14:18:59", p.get("FechaEmisionDocumentoAnular").asText());
        assertEquals("77454820", p.get("Taxid").asText());
        assertEquals("USER_TEST", p.get("Username").asText());

        digifact.anula = false;
        assertEquals("El documento ya no se puede anular.", assertThrows(DigifactClient.RechazadoException.class,
                () -> cliente.anular(cuenta, c.autorizacion(), "CF", c.emitido(), "Error de cobro")).getMessage());
    }

    @Test
    void sinSuDocumentoLaAnulacionIgualVale() {
        for (String acuse : new String[] {"", "%%% no es base64"}) {
            digifact.acuse = acuse;
            DigifactClient.Certificado c = cliente.certificar(cuenta, factura("CF", false, null));
            assertTrue(cliente.anular(cuenta, c.autorizacion(), "CF", c.emitido(), "Error de cobro").isEmpty());
            assertTrue(digifact.anulados.contains(c.autorizacion()));
        }
    }

    @Test
    void bajaElPdf() {
        String uuid = cliente.certificar(cuenta, factura("CF", false, null)).autorizacion();
        assertEquals("%PDF-1.4 " + uuid, new String(cliente.pdf(cuenta, uuid)));
    }

    private static Dte factura(String receptor, boolean dpi, Dte.Origen origen) {
        return new Dte(origen == null ? "FACT" : "NCRE", Instant.parse("2026-12-29T20:18:59.123Z"), UUID.randomUUID().toString().toUpperCase(),
                new Dte.Emisor("77454820", "Empresa", 2, "Tienda", new Dte.Direccion("CIUDAD", "01010", "Guatemala", "Guatemala"),
                        List.of(new Dte.Frase(1, 2))),
                new Dte.Receptor(receptor, dpi, "Cliente"),
                List.of(new Dte.Renglon(false, "Martillo", new BigDecimal("2"), "UNI", new BigDecimal("55"), new BigDecimal("10"), new BigDecimal("100")),
                        new Dte.Renglon(true, "Instalación", BigDecimal.ONE, "UNI", new BigDecimal("50"), BigDecimal.ZERO, new BigDecimal("50"))),
                origen);
    }
}
