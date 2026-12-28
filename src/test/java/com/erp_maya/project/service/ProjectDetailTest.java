package com.erp_maya.project.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.payable.repository.PurchaseInvoiceRepository;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.project.domain.Project;
import com.erp_maya.project.domain.ProjectCost;
import com.erp_maya.project.dto.ProjectDtos;
import com.erp_maya.project.repository.ProjectMaterialRepositories;
import com.erp_maya.project.repository.ProjectQuoteRepository;
import com.erp_maya.project.repository.ProjectRepositories;
import com.erp_maya.purchasing.repository.PurchaseOrderRepository;
import com.erp_maya.receivable.repository.PaymentRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** El detalle de un proyecto lleva los gastos que suman su ejecutado: de ahí salen sus gráficas. */
class ProjectDetailTest {

    @Test
    void elDetalleLlevaLosMismosGastosQueSumaElEjecutado() {
        ProjectDtos.Response detalle = servicio().get(4L);

        assertEquals(List.of(
                new ProjectDtos.CostResponse(1L, "material", 159L, "Tabla de pino × 6", new BigDecimal("333.00"), LocalDate.of(2026, 12, 23),
                        null, null, null, null, null),
                new ProjectDtos.CostResponse(2L, "labor", null, "Mano de obra", new BigDecimal("750.00"), LocalDate.of(2026, 12, 20),
                        null, null, null, null, null)),
                detalle.costs());
        assertEquals(new BigDecimal("1083.00"), detalle.executed());
    }

    @Test
    void laListaDeProyectosSoloLlevaElTotal() {
        ProjectDtos.Response fila = servicio().list().get(0);

        assertEquals(List.of(), fila.costs());
        assertEquals(new BigDecimal("1083.00"), fila.executed());
    }

    private static ProjectService servicio() {
        Project p = new Project();
        p.setId(4L);
        p.setCompanyId(7L);
        p.setCode("PRY-4");
        p.setStatus("open");
        p.setContractedAmount(new BigDecimal("22400"));
        List<ProjectCost> gastos = List.of(
                gasto(1L, "material", 159L, "Tabla de pino × 6", "333.00", LocalDate.of(2026, 12, 23)),
                gasto(2L, "labor", null, "Mano de obra", "750.00", LocalDate.of(2026, 12, 20)));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        return new ProjectService(repo(ProjectRepositories.Projects.class, List.of(p)), repo(ProjectRepositories.Costs.class, gastos),
                repo(ProjectMaterialRepositories.Materials.class, List.of()), null, repo(ProjectQuoteRepository.class, List.of()), null, null,
                repo(ClientRepository.class, List.of()), repo(PaymentRepository.class, List.of()), repo(PurchaseOrderRepository.class, List.of()),
                repo(PurchaseInvoiceRepository.class, List.of()), repo(SaleRepository.class, List.of()),
                null, null, null, null, null, null, null, null, null, null, tenant);
    }

    private static ProjectCost gasto(Long id, String origen, Long referencia, String descripcion, String monto, LocalDate fecha) {
        ProjectCost c = new ProjectCost();
        c.setId(id);
        c.setSource(origen);
        c.setRefId(referencia);
        c.setDescription(descripcion);
        c.setAmount(new BigDecimal(monto));
        c.setCostDate(fecha);
        return c;
    }

    /** Contesta con esas filas, o con la primera si le piden una sola. */
    private static <T> T repo(Class<T> tipo, List<?> filas) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo},
                (p, m, a) -> m.getReturnType() == Optional.class ? filas.stream().findFirst() : filas));
    }
}
