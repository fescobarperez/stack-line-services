package com.erp_maya.salud.service;

import com.erp_maya.accounting.LibroDePrueba;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.salud.domain.Charge;
import com.erp_maya.salud.domain.ChargeGroup;
import com.erp_maya.salud.domain.PatientPackage;
import com.erp_maya.salud.domain.SaludCredit;
import com.erp_maya.salud.repository.ChargeGroupRepository;
import com.erp_maya.salud.repository.ChargeRepository;
import com.erp_maya.salud.repository.PatientPackageRepository;
import com.erp_maya.salud.repository.SaludCreditRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Anular o acreditar una factura le quita al paciente lo que esa factura le dio. */
class SaludInvoiceServiceTest {

    private static final long PACIENTE = 5L;

    private final List<Charge> cobros = new ArrayList<>();
    private final List<ChargeGroup> grupos = new ArrayList<>();
    private final List<PatientPackage> paquetes = new ArrayList<>();
    private final List<SaludCredit> saldo = new ArrayList<>();
    private final SaludInvoiceService servicio = new SaludInvoiceService(
            LibroDePrueba.falso(ChargeRepository.class, Map.of("update", a -> a[0],
                    "findByCompanyIdAndSaleId", a -> cobros.stream().filter(c -> a[1].equals(c.getSaleId())).toList(),
                    "findByGroupId", a -> cobros.stream().filter(c -> a[0].equals(c.getGroupId())).toList())),
            LibroDePrueba.falso(ChargeGroupRepository.class, Map.of("update", a -> a[0],
                    "findByCompanyIdAndSaleId", a -> grupos.stream().filter(g -> a[1].equals(g.getSaleId())).toList())),
            LibroDePrueba.falso(PatientPackageRepository.class, Map.of("update", a -> a[0],
                    "findById", a -> paquetes.stream().filter(p -> a[0].equals(p.getId())).findFirst(),
                    "findByCompanyIdAndSaleId", a -> paquetes.stream().filter(p -> a[1].equals(p.getSaleId())).toList())),
            LibroDePrueba.falso(SaludCreditRepository.class, Map.of(
                    "save", a -> { saldo.add((SaludCredit) a[0]); return a[0]; },
                    "bloquear", a -> a[1],
                    "balance", a -> total(),
                    "findByCompanyIdAndSaleId", a -> saldo.stream().filter(s -> a[1].equals(s.getSaleId())).toList())),
            LibroDePrueba.deLaEmpresa());

    @Test
    void anularLaFacturaDelAnticipoLoQuitaDelSaldo() {
        anticipo(10L, "300");
        servicio.facturaAnulada(venta(10L, "FAC-10", "300"), "se equivocó", 1L);
        igual("0", total());
        assertEquals("devuelto", saldo.get(1).getKind());
        assertEquals("Factura anulada: se equivocó", saldo.get(1).getNotes());
    }

    @Test
    void siYaSeUsoNoSeAnula() {
        anticipo(10L, "300");
        mueve("aplicado", "-120", null);
        String e = falla(() -> servicio.facturaAnulada(venta(10L, "FAC-10", "300"), "se equivocó", 1L));
        assertTrue(e.contains("le quedan Q 180.00 a favor y se le devolverían Q 300.00"), e);
        igual("180", total());
        // Con una nota de crédito sí se devuelve lo que queda.
        servicio.facturaAcreditada(venta(10L, "FAC-10", "300"), venta(11L, "NCR-1", "180"), false, 1L);
        igual("0", total());
    }

    @Test
    void anularLaNotaLeRegresaSuAnticipo() {
        anticipo(10L, "300");
        Sale nota = venta(11L, "NCR-1", "100");
        nota.setRelatedSaleId(10L);
        servicio.facturaAcreditada(venta(10L, "FAC-10", "300"), nota, false, 1L);
        igual("200", total());
        servicio.notaAnulada(nota, 1L);
        igual("300", total());
    }

    @Test
    void elPaqueteSinUsarSeAnulaConSuFactura() {
        PatientPackage p = paquete(20L, 0);
        servicio.facturaAnulada(venta(20L, "FAC-20", "900"), "no lo quiso", 1L);
        assertEquals("anulado", p.getStatus());
    }

    @Test
    void elPaqueteUsadoSoloSeDevuelveConNota() {
        PatientPackage p = paquete(20L, 2);
        assertTrue(falla(() -> servicio.facturaAnulada(venta(20L, "FAC-20", "900"), "no lo quiso", 1L)).contains("2 de 10 sesiones"));
        Sale nota = venta(21L, "NCR-2", "400");
        nota.setRelatedSaleId(20L);
        servicio.facturaAcreditada(venta(20L, "FAC-20", "900"), nota, false, 1L);   // una rebaja no se lo quita
        assertEquals("activo", p.getStatus());
        servicio.facturaAcreditada(venta(20L, "FAC-20", "900"), nota, true, 1L);
        assertEquals("anulado", p.getStatus());
        servicio.notaAnulada(nota, 1L);
        assertEquals("activo", p.getStatus());
    }

    @Test
    void lasCitasDeLaFacturaVuelvenAPorCobrar() {
        ChargeGroup g = new ChargeGroup();
        g.setId(3L);
        g.setSaleId(30L);
        grupos.add(g);
        PatientPackage p = paquete(99L, 1);
        Charge a = cobro(1L, null, 3L, "0");
        a.setPatientPackageId(p.getId());
        Charge b = cobro(2L, null, 3L, "50");
        Charge ajeno = cobro(3L, 31L, null, "0");

        servicio.facturaAnulada(venta(30L, "FAC-30", "500"), "cobro doble", 1L);
        assertEquals(List.of("anulado", "anulado", "vigente"), cobros.stream().map(Charge::getStatus).toList());
        assertEquals("anulado", g.getStatus());
        assertEquals(0, p.getSessionsUsed());
        igual("50", total());   // el anticipo que había usado la segunda cita
        assertEquals("Factura anulada: cobro doble", b.getVoidReason());

        servicio.facturaAnulada(venta(31L, "FAC-31", "500"), "otra vez", 1L);
        assertEquals("anulado", ajeno.getStatus());
    }

    @Test
    void laNotaQueDejoCitasPorCobrarNoSeAnula() {
        cobro(1L, 31L, null, "0");
        Sale nota = venta(32L, "NCR-3", "500");
        nota.setRelatedSaleId(31L);
        servicio.facturaAcreditada(venta(31L, "FAC-31", "500"), nota, true, 1L);
        assertTrue(falla(() -> servicio.notaAnulada(nota, 1L)).contains("cóbralas de nuevo"));
    }

    @Test
    void unaFacturaDelPosPasaDeLargo() {
        servicio.facturaAnulada(venta(1L, "FAC-1", "80"), "error", 1L);
        servicio.facturaAcreditada(venta(1L, "FAC-1", "80"), venta(2L, "NCR-9", "80"), true, 1L);
        assertTrue(saldo.isEmpty());
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    private void anticipo(Long venta, String monto) { mueve("anticipo", monto, venta); }

    private void mueve(String tipo, String monto, Long venta) {
        SaludCredit c = new SaludCredit();
        c.setPatientId(PACIENTE);
        c.setKind(tipo);
        c.setAmount(new BigDecimal(monto));
        c.setSaleId(venta);
        saldo.add(c);
    }

    private PatientPackage paquete(Long venta, int usadas) {
        PatientPackage p = new PatientPackage();
        p.setId(60L);
        p.setName("Diez terapias");
        p.setSaleId(venta);
        p.setSessionsTotal(10);
        p.setSessionsUsed(usadas);
        p.setStatus("activo");
        paquetes.add(p);
        return p;
    }

    private Charge cobro(Long id, Long venta, Long grupo, String anticipoUsado) {
        Charge c = new Charge();
        c.setId(id);
        c.setPatientId(PACIENTE);
        c.setSaleId(venta);
        c.setGroupId(grupo);
        c.setStatus("vigente");
        c.setCreditAmount(new BigDecimal(anticipoUsado));
        cobros.add(c);
        return c;
    }

    private static Sale venta(Long id, String numero, String total) {
        Sale s = new Sale();
        s.setId(id);
        s.setDocNumber(numero);
        s.setTotal(new BigDecimal(total));
        return s;
    }

    private BigDecimal total() {
        return saldo.stream().map(SaludCredit::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String falla(Executable e) {
        return assertThrows(IllegalStateException.class, e).getMessage();
    }

    private static void igual(String esperado, BigDecimal real) {
        assertEquals(0, new BigDecimal(esperado).compareTo(real), "esperaba " + esperado + " y dio " + real);
    }
}
