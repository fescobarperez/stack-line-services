package com.erp_maya.partner.service;

import com.erp_maya.partner.domain.Supplier;
import com.erp_maya.partner.dto.SupplierDtos;
import com.erp_maya.partner.repository.SupplierRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import static com.erp_maya.accounting.LibroDePrueba.deLaEmpresa;
import static com.erp_maya.accounting.LibroDePrueba.falso;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Lo que se le debe a un proveedor lo mueven sus facturas y pagos, no su ficha. */
class SupplierServiceTest {

    @Test
    void cambiarSusDatosNoTocaLoQueSeLeDebe() {
        Supplier s = new Supplier();
        s.setName("Ferretería");
        s.setBalance(new BigDecimal("2500.00"));
        SupplierService servicio = new SupplierService(falso(SupplierRepository.class, Map.of(
                "findByIdAndCompanyId", a -> Optional.of(s), "update", a -> a[0], "save", a -> a[0])), deLaEmpresa());

        for (BigDecimal enviado : new BigDecimal[]{BigDecimal.ZERO, null, new BigDecimal("1")}) {
            var r = servicio.update(9L, new SupplierDtos.Request("Ferretería Central", "77-7", null, null, null, enviado, "active"));
            assertEquals("Ferretería Central", r.name());
            assertEquals(new BigDecimal("2500.00"), r.balance());
        }
        assertEquals(BigDecimal.ZERO, servicio.create(new SupplierDtos.Request("Nuevo", null, null, null, null, null, null)).balance());
    }
}
