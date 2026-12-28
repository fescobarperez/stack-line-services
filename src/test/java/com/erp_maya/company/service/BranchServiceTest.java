package com.erp_maya.company.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.company.domain.Branch;
import com.erp_maya.company.domain.Company;
import com.erp_maya.company.domain.Establishment;
import com.erp_maya.company.dto.BranchDtos;
import com.erp_maya.company.repository.BranchRepository;
import com.erp_maya.company.repository.EstablishmentRepository;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static com.erp_maya.accounting.LibroDePrueba.deLaEmpresa;
import static com.erp_maya.accounting.LibroDePrueba.falso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** La sucursal y cómo se llama la empresa en sus documentos. */
class BranchServiceTest {

    @Test
    void sinEstablecimientoEnLaPeticionConservaElSuyo() {
        Branch b = new Branch();
        b.setStatus("active");
        b.setEstablishment(establecimiento(4L));
        BranchService servicio = new BranchService(
                falso(BranchRepository.class, Map.of("findByIdAndCompanyId", a -> Optional.of(b), "update", a -> a[0])),
                falso(EstablishmentRepository.class, Map.of("findByIdAndCompanyId",
                        a -> a[0].equals(5L) ? Optional.of(establecimiento(5L)) : Optional.empty())), deLaEmpresa(), null);

        assertEquals(4L, servicio.update(2L, pedido(null)).establishmentId());
        assertEquals(5L, servicio.update(2L, pedido(5L)).establishmentId());
        assertThrows(ResourceNotFoundException.class, () -> servicio.update(2L, pedido(6L)));
    }

    @Test
    void elNombreDeLosDocumentosSaleDeConfiguracionYNuncaQuedaVacio() {
        Company c = new Company();
        c.setName("Registrada");
        assertEquals("Registrada / Registrada", nombres(Map.of(), c));
        assertEquals("Maderas, S.A. / Maderas, S.A.", nombres(Map.of(CompanyNames.LEGAL_KEY, " Maderas, S.A. ", CompanyNames.TRADE_KEY, " "), c));
        assertEquals("Registrada / Madera Viva", nombres(Map.of(CompanyNames.TRADE_KEY, "Madera Viva"), c));
        assertEquals(" / ", nombres(Map.of(), null));
    }

    private static String nombres(Map<String, String> ajustes, Company c) {
        return CompanyNames.legal(ajustes::get, c) + " / " + CompanyNames.trade(ajustes::get, c);
    }

    private static BranchDtos.Request pedido(Long establecimiento) {
        return new BranchDtos.Request("Central", establecimiento, null, "active");
    }

    private static Establishment establecimiento(Long id) {
        Establishment e = new Establishment();
        e.setId(id);
        return e;
    }
}
