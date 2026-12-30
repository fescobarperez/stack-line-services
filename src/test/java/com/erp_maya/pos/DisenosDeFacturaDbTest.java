package com.erp_maya.pos;

import com.erp_maya.invoice.InvoiceMark;
import com.erp_maya.invoice.InvoiceOptions;
import com.erp_maya.invoice.InvoiceSamples;
import com.erp_maya.invoice.InvoiceStyle;
import com.erp_maya.platform.controller.PlatformInvoiceDesignController;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.CompanyDesignView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.DesignIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.DesignView;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.EnableIn;
import com.erp_maya.platform.dto.PlatformInvoiceDesignDtos.PreviewIn;
import com.erp_maya.platform.security.PlatformException;
import com.erp_maya.platform.security.PlatformForbiddenException;
import com.erp_maya.platform.service.PlatformInvoiceDesignService;
import io.micronaut.json.JsonMapper;
import io.micronaut.security.authentication.Authentication;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.function.Executable;

import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El catálogo de diseños de factura y los que tiene cada empresa. Cómo correrla: {@link CajaRapidaDbTest}. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class DisenosDeFacturaDbTest extends CajaConBase {

    private static final InvoiceStyle CARTA = estilo("letter", "band", "#1d6b57");
    private static final InvoiceStyle OTRA = estilo("letter", "modern", "#893149");

    private PlatformInvoiceDesignService servicio;
    private String nombre;

    @BeforeEach
    void preparar() {
        servicio = ctx.getBean(PlatformInvoiceDesignService.class);
        nombre = "Carta " + SERIE.incrementAndGet();
    }

    private static InvoiceStyle estilo(String papel, String base, String color) {
        return new InvoiceStyle(papel, base, new InvoiceOptions(color, false, true, false, true, true, true, false, false, null, null));
    }

    private DesignView nuevo(Long deLaEmpresa) { return servicio.create(new DesignIn(nombre, deLaEmpresa, CARTA), "Ana"); }

    private DesignView publicado(Long deLaEmpresa) { return servicio.publish(nuevo(deLaEmpresa).id(), "Ana"); }

    private CompanyDesignView enLaEmpresa(long companyId, Long id) {
        return servicio.companyDesigns(companyId).designs().stream().filter(d -> d.id().equals(id)).findFirst().orElse(null);
    }

    private static void falla(String codigo, Executable que) {
        assertEquals(codigo, assertThrows(PlatformException.class, que).getCode());
    }

    @Test
    void elEstandarDeLaMigracionEsElDelMotorYNoSeToca() {
        DesignView estandar = servicio.catalog().designs().get(0);
        assertTrue(estandar.standard(), "va primero");
        assertEquals("Rollo estándar", estandar.name());
        assertEquals(InvoiceStyle.STANDARD, estandar.style(), "con las ventas de antes se dibuja el mismo");
        assertEquals(1, estandar.version());
        assertFalse(estandar.changed());
        for (Executable e : List.<Executable>of(
                () -> servicio.update(estandar.id(), new DesignIn("Otro", null, CARTA), "Ana"),
                () -> servicio.publish(estandar.id(), "Ana"), () -> servicio.retire(estandar.id(), "Ana"), () -> servicio.delete(estandar.id()),
                () -> servicio.enable(empresa, estandar.id(), new EnableIn(false, true), "Ana"))) {
            falla("STANDARD_DESIGN", e);
        }
        CompanyDesignView suyo = enLaEmpresa(empresa, estandar.id());
        assertTrue(suyo.enabled() && suyo.standard(), "lo tienen todas sin habilitarlo");
        assertFalse(servicio.duplicate(estandar.id(), "Ana").standard(), "la copia es un diseño más");
    }

    @Test
    void elCatalogoTraeUnoPublicadoPorCadaPapelYBase() {
        List<DesignView> primeros = servicio.catalog().designs().stream().filter(d -> "Stackline".equals(d.updatedBy())).toList();
        List<String> todas = InvoiceStyle.BASES.entrySet().stream().flatMap(e -> e.getValue().stream().map(b -> e.getKey() + " " + b)).sorted().toList();
        assertEquals(todas, primeros.stream().map(d -> d.style().paper() + " " + d.style().base()).sorted().toList());
        for (DesignView d : primeros) {
            assertTrue("published".equals(d.status()) && d.version() == 1 && !d.changed() && d.company() == null, d.name());
            assertEquals(d.standard(), enLaEmpresa(empresa, d.id()).enabled(), "se habilitan a mano: " + d.name());
            for (String caso : InvoiceSamples.ALL) assertFalse(servicio.preview(new PreviewIn(d.style(), caso)).html().isEmpty(), d.name());
        }
    }

    @Test
    void publicarHaceUnaVersionYGuardarNo() throws SQLException {
        DesignView d = nuevo(null);
        assertEquals("draft", d.status());
        assertNull(d.version());
        assertTrue(d.html().contains("#1d6b57") && d.html().contains("DOCUMENTO DE PRUEBA"));

        d = servicio.publish(d.id(), "Ana");
        assertEquals("published", d.status());
        assertEquals(1, d.version());
        assertEquals(1, servicio.publish(d.id(), "Ana").version(), "sin cambios no hay otra versión");

        d = servicio.update(d.id(), new DesignIn(nombre, null, OTRA), "Ana");
        assertTrue(d.changed());
        assertEquals(1, d.version());
        servicio.enable(empresa, d.id(), new EnableIn(true, null), "Ana");
        assertEquals(CARTA, enLaEmpresa(empresa, d.id()).style(), "la empresa sigue con lo publicado");

        d = servicio.publish(d.id(), "Ana");
        assertEquals(2, d.version());
        assertFalse(d.changed());
        assertEquals(OTRA, enLaEmpresa(empresa, d.id()).style());
        assertEquals("classic|letter", versionUno(d.id()).replace("band", "classic"), "la primera se queda como estaba");
    }

    private String versionUno(Long id) throws SQLException {
        try (Connection c = conexion(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT base || '|' || paper FROM invoice_design_versions WHERE version = 1 AND design_id = " + id)) {
            rs.next();
            return rs.getString(1);
        }
    }

    @Test
    void elNombreNoSeRepiteYLoQueNoExisteSeRechaza() {
        DesignView d = nuevo(null);
        falla("DESIGN_TAKEN", () -> servicio.create(new DesignIn(nombre.toUpperCase(), null, CARTA), "Ana"));
        assertEquals("Copia de " + nombre, servicio.duplicate(d.id(), "Ana").name());
        assertEquals("Copia de " + nombre + " 2", servicio.duplicate(d.id(), "Ana").name());

        PlatformException e = assertThrows(PlatformException.class, () -> servicio.create(
                new DesignIn(" ", -1L, estilo("roll_80", "band", "rojo")), "Ana"));
        assertEquals(Set.of("name", "companyId", "style.base", "style.options.color"), e.getFields().keySet());
        assertEquals(Set.of("style"), assertThrows(PlatformException.class, () -> servicio.create(new DesignIn(nombre + "x", null, null), "Ana")).getFields().keySet());
        falla("VALIDATION", () -> servicio.preview(new PreviewIn(CARTA, "otra")));
        assertTrue(servicio.preview(new PreviewIn(CARTA, "voided")).html().contains("ANULADA"));
    }

    @Test
    void elDeUnaEmpresaNoSeHabilitaAOtra() throws SQLException {
        long vecina = nuevo("INSERT INTO companies (name) VALUES ('Vecina') RETURNING id");
        DesignView d = publicado(empresa);
        assertEquals("Ferretería de prueba", d.company().name());
        assertNull(enLaEmpresa(vecina, d.id()), "ni siquiera lo ve");
        falla("DESIGN_NOT_AVAILABLE", () -> servicio.enable(vecina, d.id(), new EnableIn(true, null), "Ana"));
        servicio.enable(empresa, d.id(), new EnableIn(true, null), "Ana");
        assertTrue(enLaEmpresa(empresa, d.id()).exclusive());

        nombre = nombre + " b";
        DesignView comun = publicado(null);
        servicio.enable(vecina, comun.id(), new EnableIn(true, null), "Ana");
        falla("DESIGN_IN_USE", () -> servicio.update(comun.id(), new DesignIn(nombre, empresa, CARTA), "Ana"));
        assertEquals("Vecina", servicio.update(comun.id(), new DesignIn(nombre, vecina, CARTA), "Ana").company().name());
    }

    @Test
    void retiradoNoSeHabilitaPeroQuienLoTieneLoConserva() {
        DesignView borrador = nuevo(null);
        assertNull(enLaEmpresa(empresa, borrador.id()));
        falla("DESIGN_NOT_AVAILABLE", () -> servicio.enable(empresa, borrador.id(), new EnableIn(true, null), "Ana"));

        servicio.publish(borrador.id(), "Ana");
        assertFalse(enLaEmpresa(empresa, borrador.id()).enabled());
        servicio.enable(empresa, borrador.id(), new EnableIn(true, null), "Ana");
        assertEquals(1, servicio.get(borrador.id()).companiesCount());
        assertEquals("retired", servicio.retire(borrador.id(), "Ana").status());
        assertTrue(enLaEmpresa(empresa, borrador.id()).enabled());

        servicio.enable(empresa, borrador.id(), new EnableIn(false, null), "Ana");
        assertNull(enLaEmpresa(empresa, borrador.id()), "retirado y sin usarlo ya no aparece");
        falla("DESIGN_NOT_AVAILABLE", () -> servicio.enable(empresa, borrador.id(), new EnableIn(true, null), "Ana"));
        assertEquals("published", servicio.publish(borrador.id(), "Ana").status());

        falla("DESIGN_PUBLISHED", () -> servicio.delete(borrador.id()));
        nombre = nombre + " b";
        Long nunca = nuevo(null).id();
        servicio.delete(nunca);
        falla("NOT_FOUND", () -> servicio.get(nunca));
    }

    @Test
    void quitarUnoEnUsoPideConfirmarYDejaElEstandar() throws SQLException {
        Long id = publicado(null).id();
        assertThrows(SQLException.class, () -> asignar(id), "la base no deja asignar uno que la empresa no tiene");
        servicio.enable(empresa, id, new EnableIn(true, null), "Ana");
        servicio.enable(empresa, id, new EnableIn(true, null), "Ana");   // dos clics: no lo duplica
        long fila = asignar(id);
        assertEquals(List.of("proyectos"), enLaEmpresa(empresa, id).areas());

        PlatformException e = assertThrows(PlatformException.class, () -> servicio.enable(empresa, id, new EnableIn(false, null), "Ana"));
        assertEquals("DESIGN_IN_USE", e.getCode());
        assertTrue(e.getMessage().startsWith("Lo usa en Proyectos"), e.getMessage());
        assertTrue(enLaEmpresa(empresa, id).enabled());

        servicio.enable(empresa, id, new EnableIn(false, true), "Ana");
        assertFalse(enLaEmpresa(empresa, id).enabled());
        try (Connection c = conexion(); Statement st = c.createStatement();
             var rs = st.executeQuery("SELECT design_id, footer FROM company_invoice_assignments WHERE id = " + fila)) {
            rs.next();
            assertNull(rs.getObject(1));
            assertEquals("Vence a 30 días", rs.getString(2), "su texto se conserva");
        }
    }

    private long asignar(Long design) throws SQLException {
        return nuevo("INSERT INTO company_invoice_assignments (company_id, area, design_id, footer) VALUES (?, 'proyectos', ?, 'Vence a 30 días') RETURNING id", empresa, design);
    }

    /** Lo que viaja a la consola es lo que dice su API.md: los nulos y las listas vacías también van. */
    @Test
    void elJsonEsElDelContrato() throws IOException {
        JsonMapper json = ctx.getBean(JsonMapper.class);
        DesignIn in = json.readValue("""
                {"name": "%s", "companyId": null, "style": {"paper": "letter", "base": "band", "options": {"color": "#1d6b57", "logo": true}}}
                """.formatted(nombre), DesignIn.class);
        assertEquals(new InvoiceOptions("#1d6b57", false, true, false, false, false, false, false, false, null, null), in.style().options(), "lo que no viene va apagado");
        String vista = json.writeValueAsString(servicio.create(in, "Ana"));
        for (String dato : List.of("\"status\":\"draft\"", "\"standard\":false", "\"company\":null", "\"version\":null", "\"changed\":false",
                "\"companiesCount\":0", "\"paper\":\"letter\"", "\"companyColor\":false", "\"html\":\"<!DOCTYPE html>")) {
            assertTrue(vista.contains(dato), dato + " en " + vista);
        }
        assertTrue(json.writeValueAsString(servicio.catalog()).contains("\"bases\":{\"roll_80\":[\"classic\",\"modern\"],\"half_letter\":"));
        assertTrue(json.writeValueAsString(servicio.companyDesigns(empresa)).contains("\"areas\":[]"));
    }

    @Test
    void dondeVaAnuladaSeGuardaYEsUnCambioPorPublicar() throws IOException {
        JsonMapper json = ctx.getBean(JsonMapper.class);
        String cuerpo = """
                {"name": "%s", "style": {"paper": "letter", "base": "band", "options": {"color": "#1d6b57", "voidFrame": false,
                 "voidMark": {"x": 50, "y": %s, "size": 40, "angle": -30}}}}
                """;
        DesignView d = servicio.publish(servicio.create(json.readValue(cuerpo.formatted(nombre, "33.5"), DesignIn.class), "Ana").id(), "Ana");
        d = servicio.get(d.id());
        assertEquals(new InvoiceMark(50, 33.5, 40, -30), d.style().options().voidMark());
        assertEquals(false, d.style().options().voidFrame());
        assertFalse(d.changed());
        String vista = json.writeValueAsString(d);
        for (String dato : List.of("\"voidFrame\":false", "\"y\":33.5", "\"size\":40", "\"angle\":-30")) assertTrue(vista.contains(dato), dato + " en " + vista);
        assertTrue(servicio.preview(new PreviewIn(d.style(), "voided")).html().contains("data-mark=\"50,33.5,40,-30\""));

        assertTrue(servicio.update(d.id(), json.readValue(cuerpo.formatted(nombre, "80"), DesignIn.class), "Ana").changed(), "moverla es un cambio");
        assertEquals(2, servicio.publish(d.id(), "Ana").version());
        DesignIn fuera = json.readValue(cuerpo.formatted(nombre, "130"), DesignIn.class);
        assertTrue(assertThrows(PlatformException.class, () -> servicio.preview(new PreviewIn(fuera.style(), "voided"))).getFields().containsKey("style.options.voidMark"));
    }

    @Test
    void soloElDuenoCambia() {
        PlatformInvoiceDesignController c = ctx.getBean(PlatformInvoiceDesignController.class);
        Authentication soporte = Authentication.build("sup", Map.of("role", "support", "name", "Beto"));
        for (Executable e : List.<Executable>of(() -> c.create(new DesignIn(nombre, null, CARTA), soporte), () -> c.update(1L, null, soporte),
                () -> c.duplicate(1L, soporte), () -> c.publish(1L, soporte), () -> c.retire(1L, soporte), () -> c.delete(1L, soporte),
                () -> c.enable(empresa, 1L, new EnableIn(true, null), soporte))) {
            assertThrows(PlatformForbiddenException.class, e);
        }
        Authentication dueno = Authentication.build("due", Map.of("role", "owner", "name", "Carla"));
        assertEquals("Carla", c.create(new DesignIn(nombre, null, CARTA), dueno).body().updatedBy());
    }
}
