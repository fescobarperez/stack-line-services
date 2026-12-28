package com.erp_maya.project.service;

import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.domain.ProjectQuote;
import com.erp_maya.project.repository.ProjectQuoteRepository;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.quote.repository.QuoteRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Facturar de más se mide contra lo contratado que muestra la pantalla, no contra el campo del proyecto. */
class ProjectAuthorizationTest {

    private AuthorizationGate.Operacion pedida;
    private boolean conCotizacion = true;

    @Test
    void cuentaLoYaFacturadoContraLasCotizacionesAprobadas() {
        assertEquals(8L, servicio().autorizarFactura(4L, new BigDecimal("700"), 8L, "FAC-2"));
        assertEquals("project_overbill", pedida.tipo());
        assertEquals(new BigDecimal("110.000"), pedida.porcentaje());   // (400 + 700) / 1000; la anulada no cuenta
        assertEquals("projectId", pedida.campo());
        assertEquals(4L, pedida.dueno());
        assertEquals("FAC-2", pedida.documento());
        assertEquals("Este documento llevaría lo facturado al 110.0 % de lo contratado del proyecto PRY-4 y requiere autorización de Gerente.",
                assertThrows(IllegalStateException.class,
                        () -> servicio().autorizarFactura(4L, new BigDecimal("700"), null, "FAC-2")).getMessage());
    }

    @Test
    void sinProyectoOSinContratadoNoHayContraQueMedir() {
        assertNull(servicio().autorizarFactura(null, BigDecimal.TEN, null, "FAC-2"));
        conCotizacion = false;
        assertNull(servicio().autorizarFactura(4L, BigDecimal.TEN, null, "FAC-2"));
        assertNull(pedida);
    }

    @Test
    void elProyectoTieneQueSerDeLaEmpresa() {
        assertThrows(ResourceNotFoundException.class, () -> servicio().autorizarFactura(99L, BigDecimal.TEN, null, "FAC-2"));
    }

    private ProjectService servicio() {
        Project p = new Project();
        p.setId(4L);
        p.setCompanyId(7L);
        p.setCode("PRY-4");
        p.setCurrency("GTQ");
        p.setContractedAmount(BigDecimal.ZERO);
        ProjectQuote enlace = new ProjectQuote();
        enlace.setQuoteId(10L);
        Quote q = new Quote();
        q.setStatus("aprobada");
        q.setTotal(new BigDecimal("1000"));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        AuthorizationGate gate = new AuthorizationGate(null, null, null, null) {
            @Override public Long exigir(Operacion op, Long autorizacion, UnaryOperator<String> falta) {
                pedida = op;
                if (autorizacion == null) throw new IllegalStateException(falta.apply("Gerente"));
                return autorizacion;
            }
        };
        return new ProjectService(
                repo(ProjectRepositories.Projects.class, a -> a[0].equals(4L) ? Optional.of(p) : Optional.empty()), null, null,
                repo(QuoteRepository.class, a -> Optional.of(q)),
                repo(ProjectQuoteRepository.class, a -> conCotizacion ? List.of(enlace) : List.of()),
                null, null, null, null, null, null,
                repo(SaleRepository.class, a -> List.of(venta("400", "paid"), venta("900", "cancelled"))),
                null, null, null, null, null, gate, null, null, null, null, tenant);
    }

    private static Sale venta(String total, String estado) {
        Sale s = new Sale() {
            @Override public BigDecimal getSignedTotal() { return new BigDecimal(total); }
        };
        s.setStatus(estado);
        return s;
    }

    private static <T> T repo(Class<T> tipo, java.util.function.Function<Object[], Object> respuesta) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, a) -> respuesta.apply(a)));
    }
}
