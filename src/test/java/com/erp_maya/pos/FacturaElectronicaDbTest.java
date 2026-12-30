package com.erp_maya.pos;

import com.erp_maya.authorization.service.AuthorizationDefaults;
import com.erp_maya.fel.digifact.DigifactDePrueba;
import com.erp_maya.fel.digifact.DigifactDePrueba.Modo;
import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.service.FelEmission;
import com.erp_maya.fel.service.FelJobs;
import com.erp_maya.fel.service.FelService;
import com.erp_maya.platform.dto.PlatformFelDtos;
import com.erp_maya.platform.service.PlatformFelService;
import com.erp_maya.invoice.InvoiceDocument;
import com.erp_maya.invoice.InvoiceLook;
import com.erp_maya.invoice.InvoiceText;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.SaleService;
import com.erp_maya.pos.service.SaleTicketService;
import com.erp_maya.pos.service.SaleVoidService;
import com.erp_maya.returns.dto.CreditNoteDtos;
import com.erp_maya.returns.service.CreditNoteService;
import com.fasterxml.jackson.databind.JsonNode;
import io.micronaut.data.model.Pageable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La venta, su factura y un certificador que contesta, se tarda, rechaza o se cae a la mitad. Lo que
 * importa se mira en los dos lados: qué quedó en el ERP y cuántas facturas emitió Digifact.
 */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = ".+")
class FacturaElectronicaDbTest extends CajaConBase {

    private static final String NIT = "77454820";

    private DigifactDePrueba digifact;
    private Long martillo;

    @BeforeEach
    void empresaQueCertifica() throws Exception {
        // El reintento atiende a todas las empresas: lo que dejó otra prueba, u otra corrida, no puede salir en esta.
        ejecutar("UPDATE fel_documents SET status = 'descartado' WHERE status IN ('pendiente', 'rechazado')");
        digifact = new DigifactDePrueba();
        apuntarA(digifact.url());
        activar(true, null);
        en(() -> { ctx.getBean(AuthorizationDefaults.class).seed(empresa); return null; });
        martillo = producto(null, "Martillo", null, "100", null, null, List.of());
        ajustar(martillo, central, "50");
    }

    @AfterEach
    void apagarDigifact() {
        digifact.close();
    }

    // ── Vender ───────────────────────────────────────────────────────────

    @Test
    void laVentaSeGuardaYSuFacturaSaleEnseguida() throws Exception {
        ejecutar("INSERT INTO company_settings (company_id, setting_key, setting_value, category) VALUES (?, 'fel.resolution', '2026-43-XX-0042', 'fel') "
                + "ON CONFLICT (company_id, setting_key) DO NOTHING", empresa);
        SaleDtos.Response v = vender("FACT", martillo, "2", "100");
        FelDtos.Response f = esperar(v.id(), "autorizado");

        assertEquals(1, digifact.certificados().size());
        assertEquals(digifact.certificados().getFirst().uuid(), f.uuid());
        assertEquals(f.uuid(), f.authorizationNumber());
        assertEquals(f.uuid().substring(0, 8), f.series());
        assertEquals("pruebas", f.mode());
        assertNull(f.lastError());

        SaleDtos.Ticket t = ticket(v.id());
        assertEquals("autorizado", t.fel().status());
        assertEquals("Sujeto a retención definitiva ISR", t.fel().phrases());
        assertNull(t.fel().resolution(), "lo que vale es la autorización de la SAT");
        assertEquals(NIT, t.companyNit(), "el emisor impreso es el que certificó");
        assertEquals("Emisor de prueba", t.legalName());
        String papel = InvoiceDocument.html(t, InvoiceLook.STANDARD, null);
        assertTrue(papel.contains(f.uuid()) && papel.contains("SIN VALIDEZ FISCAL") && papel.contains("DIGIFACT SERVICIOS"), papel);
        assertTrue(en(() -> ctx.getBean(FelService.class).xml(f.id())).contains(f.uuid()));
        assertTrue(new String(en(() -> ctx.getBean(FelService.class).pdf(f.id()))).startsWith("%PDF"));
    }

    @Test
    void yaCertificadaSeLlamaComoLaSatYElCorrelativoLaSigueEncontrando() {
        Long cliente = cliente(NIT, "Constructora");
        digifact.modo = Modo.CORTA_DESPUES;
        SaleDtos.Response v = venderA(cliente, "FACT", "3");
        FelDtos.Response f = esperarIntento(v.id());
        assertNull(venta(v.id()).fiscalNumber(), "la SAT todavía no contesta");
        assertEquals(v.docNumber(), numeroImpreso(v.id()));
        digifact.modo = Modo.NORMAL;
        yaLeToca(f.id());
        ctx.getBean(FelJobs.class).reintentarPendientes();

        f = dte(v.id());
        String numero = f.series() + "-" + f.number();
        assertEquals(numero, venta(v.id()).fiscalNumber());
        assertEquals(v.docNumber(), venta(v.id()).docNumber(), "las partidas y el inventario la nombran así");
        assertEquals(numero, numeroImpreso(v.id()));
        for (String q : List.of(f.number(), numero.toLowerCase(), v.docNumber())) {
            assertEquals(List.of(numero), en(() -> ctx.getBean(CreditNoteService.class).options(q)).stream()
                    .map(CreditNoteDtos.SaleOption::docNumber).toList(), q);
        }

        CreditNoteDtos.Response nota = notaDeCredito(v.id());
        assertEquals(numero, nota.ticketRef());
        FelDtos.Response n = esperar(nota.documentId(), "autorizado");
        assertEquals(numero, ticket(nota.documentId()).relatedDocNumber());
        CreditNoteDtos.Response guardada = en(() -> ctx.getBean(CreditNoteService.class).list(Pageable.from(0, 50))).getContent().stream()
                .filter(x -> x.id().equals(nota.id())).findFirst().orElseThrow();
        assertEquals(n.series() + "-" + n.number(), guardada.docNumber());
        assertEquals(numero, guardada.ticketRef());

        assertTrue(error(() -> anular(v.id())).contains("La venta " + numero + " tiene notas"));
        anular(nota.documentId());
        anular(v.id());
        assertEquals(numero, venta(v.id()).fiscalNumber(), "anulada sigue siendo la misma factura");
    }

    private String numeroImpreso(Long venta) {
        return InvoiceText.numero(ticket(venta));
    }

    @Test
    void conFraccionesYDescuentosLaFacturaSumaLoMismoQueLaVenta() throws Exception {
        Long cable = producto(null, "Cable THHN", null, "8.15", "0.001", null, List.of());
        ajustar(cable, central, "100");
        SaleDtos.Response v = en(() -> ctx.getBean(SaleService.class).create(new SaleDtos.Request(null, "FACT", null, null, null,
                cliente(NIT, "Constructora"), central, null, turno, "efectivo", "paid", false, new BigDecimal("7.77"), null, null,
                List.of(renglon(cable, "12.375", "8.15"), renglon(martillo, "1", "100"),
                        new SaleDtos.ItemRequest(null, "Flete", BigDecimal.ONE, new BigDecimal("25"), null, null, null))), null));
        esperar(v.id(), "autorizado");

        JsonNode nuc = digifact.recibidos.getFirst();
        assertEquals("218.09", v.total().toPlainString());
        assertEquals("218.090000", nuc.at("/Totals/GrandTotal/InvoiceTotal").asText());
        assertEquals(NIT, nuc.at("/Buyer/TaxID").asText());
        assertEquals("Servicio", nuc.at("/Items/2/Type").asText());
        BigDecimal suma = BigDecimal.ZERO;
        for (JsonNode i : nuc.get("Items")) {
            BigDecimal total = new BigDecimal(i.at("/Totals/TotalItem").asText());
            BigDecimal iva = new BigDecimal(i.at("/Taxes/Tax/0/Amount").asText());
            assertEquals(0, new BigDecimal(i.at("/Taxes/Tax/0/TaxableAmount").asText()).add(iva).compareTo(total));
            suma = suma.add(total);
        }
        assertEquals(0, suma.compareTo(v.total()));
    }

    @Test
    void siSeCortaLaConexionALaMitadQuedaUnaFactura() {
        digifact.modo = Modo.CORTA_DESPUES;
        SaleDtos.Response v = vender("FACT", martillo, "1", "100");
        FelDtos.Response f = esperarIntento(v.id());
        assertEquals("pendiente", f.status());
        assertEquals("paid", venta(v.id()).status(), "la venta no espera a la factura");
        assertEquals("pendiente", ticket(v.id()).fel().status());
        assertTrue(InvoiceDocument.html(ticket(v.id()), InvoiceLook.STANDARD, null).contains("en proceso de certificación"));

        digifact.modo = Modo.NORMAL;
        yaLeToca(f.id());
        ctx.getBean(FelJobs.class).reintentarPendientes();
        assertEquals("autorizado", dte(v.id()).status());
        assertEquals(digifact.certificados().getFirst().uuid(), dte(v.id()).uuid());
        assertEquals(1, digifact.certificados().size(), "ni cero ni dos");
        assertEquals(List.of("FACT"), digifact.recibidos.stream().map(n -> n.at("/Header/DocType").asText()).distinct().toList());
        assertEquals(referencia(0), referencia(1), "el reintento es el mismo documento");
    }

    @Test
    void siSeCortaAntesDeCertificarElReintentoLaEmite() {
        digifact.modo = Modo.CORTA_ANTES;
        Long venta = vender("FACT", martillo, "1", "100").id();
        FelDtos.Response f = esperarIntento(venta);
        assertEquals(0, digifact.certificados().size());

        digifact.modo = Modo.NORMAL;
        assertEquals("autorizado", reenviar(f.id(), null, null).status());
        assertEquals(1, digifact.certificados().size());
    }

    @Test
    void siFaltaUnDatoDelEmisorLoDiceYSaleAlCompletarlo() throws Exception {
        digifact.modo = Modo.CORTA_ANTES;
        Long venta = vender("FACT", martillo, "1", "100").id();
        FelDtos.Response f = esperarIntento(venta);
        digifact.modo = Modo.NORMAL;

        ejecutar("UPDATE company_fel_settings SET postal_code = NULL WHERE company_id = ?", empresa);
        yaLeToca(f.id());
        ctx.getBean(FelJobs.class).reintentarPendientes();
        FelDtos.Response espera = dte(venta);
        assertEquals("pendiente", espera.status());
        assertEquals("Faltan datos del emisor: código postal. Los completa Stackline.", espera.lastError());
        assertTrue(espera.attempts() > f.attempts(), "espera su turno en lugar de volver en cada ciclo");

        activar(true, null);
        assertEquals("autorizado", reenviar(f.id(), null, null).status());
        assertEquals(1, digifact.certificados().size());
    }

    @Test
    void dosQueLaEnvianALaVezEmitenUna() {
        digifact.demoraMs = 400;
        Long venta = vender("FACT", martillo, "1", "100").id();
        Long id = dte(venta).id();
        CompletableFuture<?> uno = CompletableFuture.runAsync(() -> ctx.getBean(FelEmission.class).enviar(id));
        CompletableFuture<?> otro = CompletableFuture.runAsync(() -> ctx.getBean(FelEmission.class).enviarYEsperar(id));
        CompletableFuture.allOf(uno, otro).join();
        esperar(venta, "autorizado");
        assertEquals(1, digifact.recibidos.size());
    }

    // ── Rechazadas ───────────────────────────────────────────────────────

    @Test
    void unaRechazadaSeCorrigeYSeReenvia() {
        digifact.modo = Modo.RECHAZA;
        Long cliente = cliente("576937K", "Cliente con NIT inactivo");
        Long venta = venderA(cliente, "FACT", null).id();
        FelDtos.Response f = esperar(venta, "rechazado");
        assertEquals("El NIT del receptor está inactivo.", f.lastError());
        // No se reintenta sola: contestarían lo mismo.
        yaLeToca(f.id());
        ctx.getBean(FelJobs.class).reintentarPendientes();
        assertEquals(1, digifact.recibidos.size());

        digifact.modo = Modo.NORMAL;
        FelDtos.Response corregida = reenviar(f.id(), "7745482-0", "Digifact");
        assertEquals("autorizado", corregida.status());
        assertEquals(NIT, corregida.receptorNit());
        assertNull(corregida.lastError());
        assertEquals(NIT, ticket(venta).clientNit());
        assertNotEquals(referencia(0), referencia(1), "con la misma referencia contestarían lo mismo");
        assertThrows(IllegalStateException.class, () -> reenviar(f.id(), null, null), "ya está certificada");
    }

    @Test
    void loQueLaSatRechazariaSeDiceAntesDeCobrar() {
        BigDecimal habia = existencia(martillo);
        Long malEscrito = cliente("1234567-1", "Ferretería");
        assertTrue(error(() -> venderA(malEscrito, "FACT", null)).contains("El NIT 1234567-1 de Ferretería no es válido"));
        assertTrue(error(() -> vender("FCAM", martillo, "1", "100")).contains("FCAM"));

        activar(true, "2500");
        assertTrue(error(() -> vender("FACT", martillo, "25", "100")).contains("Q 2500.00"));
        esperar(vender("FACT", martillo, "24", "100").id(), "autorizado");
        esperar(venderA(cliente(NIT, "Constructora"), "FACT", "25").id(), "autorizado");
        assertEquals(0, habia.subtract(new BigDecimal("49")).compareTo(existencia(martillo)), "lo que no se facturó no salió de bodega");
        assertEquals(2, digifact.recibidos.size());
    }

    // ── Anular ───────────────────────────────────────────────────────────

    @Test
    void alAnularPrimeroVaLaSat() {
        Long venta = vender("FACT", martillo, "1", "100").id();
        String uuid = esperar(venta, "autorizado").uuid();
        BigDecimal habia = existencia(martillo);

        digifact.anula = false;
        String error = error(() -> anular(venta));
        assertTrue(error.contains("sigue vigente") && error.contains("ya no se puede anular"), error);
        assertEquals("paid", venta(venta).status());
        assertEquals("autorizado", dte(venta).status());
        assertEquals(0, habia.compareTo(existencia(martillo)), "nada se deshizo a medias");

        digifact.anula = true;
        assertEquals("cancelled", anular(venta).status());
        assertEquals(List.of(uuid), digifact.anulados);
        FelDtos.Response anulado = dte(venta);
        assertEquals("anulado", anulado.status());
        assertEquals(0, habia.add(BigDecimal.ONE).compareTo(existencia(martillo)));

        // Queda el documento de la anulación, además del de la factura.
        assertTrue(anulado.annulmentXml());
        assertEquals(DigifactDePrueba.anulacion(uuid), en(() -> ctx.getBean(FelService.class).xmlDeAnulacion(anulado.id())));
        assertTrue(en(() -> ctx.getBean(FelService.class).xml(anulado.id())).contains("GTDocumento"));
    }

    @Test
    void siLaSatYaLaHabiaAnuladoElErpSoloTermina() {
        Long venta = vender("FACT", martillo, "1", "100").id();
        digifact.anulados.add(esperar(venta, "autorizado").uuid());   // Se anuló y el ERP no llegó a guardarlo.
        assertEquals("cancelled", anular(venta).status());
        assertEquals("anulado", dte(venta).status());
        assertFalse(dte(venta).annulmentXml(), "ese documento ya no lo devuelven");
        assertThrows(com.erp_maya.common.ResourceNotFoundException.class, () -> en(() -> ctx.getBean(FelService.class).xmlDeAnulacion(dte(venta).id())));
    }

    @Test
    void siNoSeSabeSiSalioSeAveriguaAntesDeAnular() {
        digifact.modo = Modo.CORTA_DESPUES;
        Long venta = vender("FACT", martillo, "1", "100").id();
        esperarIntento(venta);
        digifact.modo = Modo.CORTA_ANTES;
        // Con la referencia repetida contesta que ya existe: aparece, y se anula.
        assertEquals("cancelled", anular(venta).status());
        assertEquals(List.of(digifact.certificados().getFirst().uuid()), digifact.anulados);

        Long otra = vender("FACT", martillo, "1", "100").id();
        esperarIntento(otra);
        assertTrue(error(() -> anular(otra)).contains("no ha contestado"));
        assertEquals("paid", venta(otra).status());
    }

    @Test
    void laQueNuncaSalioSeDescarta() throws SQLException {
        apuntarA("http://127.0.0.1:1/api");
        Long venta = vender("FACT", martillo, "1", "100").id();
        assertTrue(esperarIntento(venta).lastError().contains("No se pudo conectar"));
        assertEquals("cancelled", anular(venta).status());
        assertEquals("descartado", dte(venta).status());
        assertTrue(digifact.recibidos.isEmpty() && digifact.anulaciones.isEmpty());
        assertNull(ticket(venta).fel());
    }

    // ── Notas ────────────────────────────────────────────────────────────

    @Test
    void laNotaDeCreditoYLaDeDebitoDicenQueFacturaModifican() {
        Long cliente = cliente(NIT, "Constructora");
        SaleDtos.Response factura = venderA(cliente, "FACT", "3");
        FelDtos.Response original = esperar(factura.id(), "autorizado");

        CreditNoteDtos.Response nota = notaDeCredito(factura.id());
        esperar(nota.documentId(), "autorizado");
        JsonNode nuc = digifact.recibidos.getLast();
        assertEquals("NCRE", nuc.at("/Header/DocType").asText());
        assertEquals(original.uuid(), nuc.at("/AdditionalDocumentInfo/AdditionalInfo/0/AditionalInfo/0/Value").asText());
        assertEquals("100.000000", nuc.at("/Totals/GrandTotal/InvoiceTotal").asText());
        CreditNoteDtos.Response guardada = en(() -> ctx.getBean(CreditNoteService.class).get(nota.id()));
        assertEquals("autorizada", guardada.felStatus());
        assertEquals(dte(nota.documentId()).uuid(), guardada.felUuid());

        SaleDtos.Response debito = en(() -> ctx.getBean(SaleService.class).create(new SaleDtos.Request(null, "NDEB", null, factura.id(), "Flete que faltó",
                cliente, central, null, turno, "efectivo", "paid", false, null, null, null,
                List.of(new SaleDtos.ItemRequest(null, "Flete", BigDecimal.ONE, new BigDecimal("50"), null, null, null))), null));
        esperar(debito.id(), "autorizado");
        assertEquals("NDEB", digifact.recibidos.getLast().at("/AdditionalDocumentInfo/AdditionalInfo/0/Code").asText());

        assertEquals("cancelled", anular(nota.documentId()).status());
        assertEquals("cancelled", anular(debito.id()).status());
        assertEquals("cancelled", anular(factura.id()).status());
        assertEquals(3, digifact.anulados.size());
    }

    @Test
    void unaNotaRechazadaSeReenviaDesdeDevoluciones() {
        Long factura = venderA(cliente(NIT, "Constructora"), "FACT", "2").id();
        esperar(factura, "autorizado");
        digifact.modo = Modo.RECHAZA;
        CreditNoteDtos.Response nota = notaDeCredito(factura);
        assertEquals("pendiente", nota.felStatus());
        esperar(nota.documentId(), "rechazado");
        assertEquals("rechazada", en(() -> ctx.getBean(CreditNoteService.class).get(nota.id())).felStatus());
        digifact.modo = Modo.NORMAL;
        assertTrue(en(() -> ctx.getBean(FelService.class).reenviarDeVenta(nota.documentId())));
        assertEquals("autorizada", en(() -> ctx.getBean(CreditNoteService.class).get(nota.id())).felStatus());
        assertFalse(en(() -> ctx.getBean(FelService.class).reenviarDeVenta(nota.documentId())), "ya no hay nada que reenviar");
    }

    @Test
    void aConsumidorFinalNoHayNotas() {
        Long venta = vender("FACT", martillo, "1", "100").id();
        esperar(venta, "autorizado");
        assertTrue(error(() -> en(() -> ctx.getBean(CreditNoteService.class).returnable(venta, null))).contains("consumidor final"));
        assertTrue(error(() -> en(() -> ctx.getBean(SaleService.class).create(new SaleDtos.Request(null, "NDEB", null, venta, "Flete que faltó",
                null, central, null, turno, "efectivo", "paid", false, null, null, null,
                List.of(new SaleDtos.ItemRequest(null, "Flete", BigDecimal.ONE, new BigDecimal("50"), null, null, null))), null)))
                .contains("notas de débito a consumidor final"));
        assertEquals(1, digifact.recibidos.size(), "ni siquiera se envía");
    }

    // ── Antes de activarla ───────────────────────────────────────────────

    @Test
    void loSimuladoSigueSimulado() {
        activar(false, null);
        Long vieja = venderA(cliente(NIT, "Constructora"), "FACT", "2").id();
        assertEquals("autorizado", dte(vieja).status());
        assertEquals("simulado", dte(vieja).mode());
        assertNull(venta(vieja).fiscalNumber(), "su serie y su número son inventados");

        activar(true, null);
        ctx.getBean(FelJobs.class).reintentarPendientes();
        CreditNoteDtos.Response nota = notaDeCredito(vieja);
        assertEquals("autorizada", nota.felStatus());
        assertEquals("simulado", dte(nota.documentId()).mode());
        anular(nota.documentId());
        anular(vieja);
        assertEquals("anulado", dte(vieja).status());
        assertTrue(digifact.recibidos.isEmpty() && digifact.anulaciones.isEmpty(), "de lo anterior no sale nada");
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static void apuntarA(String url) throws SQLException {
        ejecutar("INSERT INTO fel_certifiers (code, name, test_url, prod_url) VALUES ('digifact', 'Digifact', ?, 'https://produccion.test') "
                + "ON CONFLICT (code) DO UPDATE SET test_url = EXCLUDED.test_url", url);
    }

    private static void activar(boolean certifica, String tope) {
        PlatformFelService consola = ctx.getBean(PlatformFelService.class);
        Long certificador = consola.catalog().certifiers().getFirst().id();
        consola.save(empresa, new PlatformFelDtos.CompanyFelIn(certificador, "pruebas", "GT.000077454820.PRUEBA", "clave", certifica,
                new PlatformFelDtos.Issuer("Emisor de prueba", 2, false, 2, "Establecimiento de prueba", "CIUDAD", "01010", "Guatemala",
                        "Guatemala", tope == null ? null : new BigDecimal(tope).setScale(2))), "Prueba");
    }

    private static Long cliente(String nit, String nombre) {
        try {
            return nuevo("INSERT INTO clients (company_id, name, nit) VALUES (?, ?, ?) RETURNING id", empresa, nombre, nit);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private SaleDtos.Response venderA(Long cliente, String tipo, String cantidad) {
        return en(() -> ctx.getBean(SaleService.class).create(new SaleDtos.Request(null, tipo, null, null, null, cliente, central, null,
                turno, "efectivo", "paid", false, null, null, null,
                List.of(renglon(martillo, cantidad == null ? "1" : cantidad, "100"))), null));
    }

    private CreditNoteDtos.Response notaDeCredito(Long venta) {
        return en(() -> {
            CreditNoteService notas = ctx.getBean(CreditNoteService.class);
            Long renglon = notas.returnable(venta, null).lines().getFirst().saleItemId();
            return notas.create(new CreditNoteDtos.Request(venta, "devolucion", "Salió defectuoso", "efectivo", turno,
                    List.of(new CreditNoteDtos.ItemRequest(renglon, BigDecimal.ONE)), null), null);
        });
    }

    private static SaleDtos.Response venta(Long id) {
        return en(() -> ctx.getBean(SaleService.class).get(id));
    }

    private static SaleDtos.Response anular(Long id) {
        return en(() -> ctx.getBean(SaleVoidService.class).anular(id, "Error de cobro", null));
    }

    private static SaleDtos.Ticket ticket(Long id) {
        return en(() -> ctx.getBean(SaleTicketService.class).ticket(id));
    }

    private static FelDtos.Response reenviar(Long id, String nit, String nombre) {
        return en(() -> ctx.getBean(FelService.class).reenviar(id, new FelDtos.RetryRequest(nit, nombre)));
    }

    private String referencia(int envio) {
        return digifact.recibidos.get(envio).at("/AdditionalDocumentInfo/AdditionalInfo/0/Code").asText();
    }

    private static String error(org.junit.jupiter.api.function.Executable que) {
        return assertThrows(IllegalStateException.class, que).getMessage();
    }

    private static FelDtos.Response dte(Long venta) {
        return en(() -> ctx.getBean(FelService.class).list(io.micronaut.data.model.Pageable.from(0, 200))).getContent().stream()
                .filter(d -> venta.equals(d.saleId())).findFirst().orElseThrow();
    }

    /** La factura sale en otro hilo, después de guardar la venta. */
    private static FelDtos.Response esperar(Long venta, String estado) {
        return hasta(venta, d -> estado.equals(d.status()));
    }

    /** Hasta que terminó un intento que no la certificó. */
    private static FelDtos.Response esperarIntento(Long venta) {
        return hasta(venta, d -> d.attempts() > 0 && d.lastError() != null);
    }

    private static FelDtos.Response hasta(Long venta, java.util.function.Predicate<FelDtos.Response> listo) {
        FelDtos.Response d = dte(venta);
        for (int i = 0; i < 100 && !listo.test(d); i++) {
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            d = dte(venta);
        }
        assertTrue(listo.test(d), d.toString());
        return d;
    }

    private static void yaLeToca(Long dte) {
        try {
            ejecutar("UPDATE fel_documents SET next_attempt_at = now() WHERE id = ?", dte);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void ejecutar(String sql, Object... valores) throws SQLException {
        try (Connection c = DriverManager.getConnection(URL, "erp_maya", CLAVE); PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < valores.length; i++) ps.setObject(i + 1, valores[i]);
            ps.executeUpdate();
        }
    }
}
