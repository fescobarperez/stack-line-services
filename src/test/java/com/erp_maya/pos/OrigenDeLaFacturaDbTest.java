package com.erp_maya.pos;

import com.erp_maya.pos.domain.SaleOrigin;
import com.erp_maya.pos.dto.SaleDtos;
import com.erp_maya.pos.service.SaleService;
import com.erp_maya.returns.dto.CreditNoteDtos;
import com.erp_maya.returns.service.CreditNoteService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** De qué parte del ERP salió cada factura: de eso depende con qué diseño se imprime. Cómo correrla: {@link CajaRapidaDbTest}. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class OrigenDeLaFacturaDbTest extends CajaConBase {

    private Long caja;
    private Long proyecto;
    private Long clinica;

    @BeforeEach
    void unaDeCadaParte() throws SQLException {
        caja = vender("FACT", producto(null, "Martillo", null, "100", null, null, List.of()), "2", "100").id();
        long cliente = nuevo("INSERT INTO clients (company_id, name) VALUES (?, 'Constructora') RETURNING id", empresa);
        long id = nuevo("INSERT INTO projects (company_id, code, name, client_id) VALUES (?, ?, 'Techo', ?) RETURNING id",
                empresa, "PRY-" + SERIE.incrementAndGet(), cliente);
        proyecto = en(() -> ctx.getBean(SaleService.class).create(pedido("FACT", null, id), null)).id();
        clinica = en(() -> ctx.getBean(SaleService.class).createInterna(pedido("FACT", null, null), SaleOrigin.SALUD)).id();
    }

    @Test
    void cadaFacturaSabeDeDondeSalio() throws SQLException {
        assertEquals("pos", origen(caja));
        assertEquals("proyectos", origen(proyecto));
        assertEquals("salud", origen(clinica));
    }

    @Test
    void laNotaLlevaElDeLaFacturaQueModifica() throws SQLException {
        for (Long factura : List.of(caja, proyecto, clinica)) {
            Long debito = en(() -> ctx.getBean(SaleService.class).create(pedido("NDEB", factura, null), null)).id();
            assertEquals(origen(factura), origen(debito));
            assertEquals(origen(factura), origen(notaDeCredito(factura)));
        }
    }

    /** Las que ya existían cuando se agregó la columna: todas empezaron en «pos». */
    @Test
    void laMigracionReconoceLasQueYaEstaban() throws SQLException, IOException {
        Long notaProyecto = notaDeCredito(proyecto);
        Long notaClinica = notaDeCredito(clinica);
        nuevo("INSERT INTO salud_charge_groups (company_id, sale_id, bill_to_name, total) VALUES (?, ?, 'Paciente', 100) RETURNING id", empresa, clinica);
        try (Connection c = conexion(); Statement st = c.createStatement()) {
            // En una sola transacción: las otras pruebas corren a la vez sobre la misma base y no tienen que verlo a medias.
            c.setAutoCommit(false);
            st.execute("UPDATE sales SET origin = 'pos' WHERE company_id = " + empresa);
            for (String paso : migracion().split(";")) {
                String sql = paso.lines().filter(l -> !l.startsWith("--")).reduce("", (a, b) -> a + "\n" + b).strip();
                if (sql.startsWith("UPDATE sales")) st.execute(sql);
            }
            c.commit();
        }
        assertEquals("pos", origen(caja));
        assertEquals("proyectos", origen(proyecto));
        assertEquals("proyectos", origen(notaProyecto));
        assertEquals("salud", origen(clinica));
        assertEquals("salud", origen(notaClinica));
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private static SaleDtos.Request pedido(String tipo, Long relacionada, Long proyecto) {
        return new SaleDtos.Request(null, tipo, null, relacionada, relacionada == null ? null : "Flete que faltó", null, central, null, turno,
                "efectivo", "paid", false, null, null, proyecto,
                List.of(new SaleDtos.ItemRequest(null, "Servicio", BigDecimal.ONE, new BigDecimal("100"), null, null, null)));
    }

    private static Long notaDeCredito(Long factura) {
        return en(() -> {
            CreditNoteService notas = ctx.getBean(CreditNoteService.class);
            Long renglon = notas.returnable(factura, null).lines().getFirst().saleItemId();
            return notas.create(new CreditNoteDtos.Request(factura, "devolucion", "Salió defectuoso", "efectivo", turno,
                    List.of(new CreditNoteDtos.ItemRequest(renglon, BigDecimal.ONE)), null), null);
        }).documentId();
    }

    private static String migracion() throws IOException {
        try (InputStream in = Objects.requireNonNull(
                OrigenDeLaFacturaDbTest.class.getResourceAsStream("/db/changelog/changes/152_sale_origin.sql"))) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static String origen(Long venta) throws SQLException {
        try (Connection c = conexion(); PreparedStatement ps = c.prepareStatement("SELECT origin FROM sales WHERE id = ?")) {
            ps.setLong(1, venta);
            ResultSet r = ps.executeQuery();
            r.next();
            return r.getString(1);
        }
    }
}
