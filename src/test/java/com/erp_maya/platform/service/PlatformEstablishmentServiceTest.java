package com.erp_maya.platform.service;

import com.erp_maya.company.domain.Company;
import com.erp_maya.company.domain.Establishment;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.company.repository.EstablishmentRepository;
import com.erp_maya.platform.controller.PlatformCompanyController;
import com.erp_maya.platform.dto.PlatformCompanyDtos.EstablishmentIn;
import com.erp_maya.platform.dto.PlatformCompanyDtos.EstablishmentView;
import com.erp_maya.platform.security.PlatformException;
import com.erp_maya.platform.security.PlatformForbiddenException;
import io.micronaut.http.HttpStatus;
import io.micronaut.security.authentication.Authentication;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.erp_maya.accounting.LibroDePrueba.falso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Los locales de una empresa ante la SAT: completos, sin números repetidos y sin tocar los de otra. */
class PlatformEstablishmentServiceTest {

    private final List<Establishment> guardados = new ArrayList<>();
    private final PlatformEstablishmentService servicio = new PlatformEstablishmentService(
            falso(CompanyRepository.class, Map.of("findById", a -> a[0].equals(9L) ? Optional.empty() : Optional.of(new Company()))),
            falso(EstablishmentRepository.class, Map.of(
                    "findByCompanyId", a -> guardados.stream().filter(e -> e.getCompanyId().equals(a[0])).toList(),
                    "findByIdAndCompanyId", a -> guardados.stream().filter(e -> e.getId().equals(a[0]) && e.getCompanyId().equals(a[1])).findFirst(),
                    "save", a -> {
                        Establishment e = (Establishment) a[0];
                        e.setId(guardados.size() + 1L);
                        guardados.add(e);
                        return e;
                    },
                    "update", a -> a[0])));

    @Test
    void agregaYCorrigeUnLocalConTodosSusDatos() {
        EstablishmentView v = servicio.create(1L, local(2, " Tienda Zona 10 ", "01010", " "));
        assertEquals("Tienda Zona 10", v.commercialName());
        assertEquals("01010", v.postalCode());
        assertNull(v.phone());
        assertEquals("active", guardados.getFirst().getStatus());
        assertEquals(1L, guardados.getFirst().getCompanyId());

        // Guardar sin cambiar el número no choca consigo mismo.
        assertEquals("Tienda Oakland", servicio.update(1L, v.id(), local(2, "Tienda Oakland", "01010", "2222-3333")).commercialName());
        assertEquals(3, servicio.update(1L, v.id(), local(3, "Tienda Oakland", "01010", null)).satCode());
        assertEquals(1, guardados.size());
    }

    @Test
    void cadaNumeroEsDeUnSoloLocalDeLaEmpresa() {
        servicio.create(1L, local(1, "Central", "01001", null));
        Long segundo = servicio.create(1L, local(2, "Zona 10", "01010", null)).id();
        for (PlatformException e : List.of(
                assertThrows(PlatformException.class, () -> servicio.create(1L, local(1, "Otra", "01001", null))),
                assertThrows(PlatformException.class, () -> servicio.update(1L, segundo, local(1, "Zona 10", "01010", null))))) {
            assertEquals(HttpStatus.CONFLICT, e.getStatus());
            assertEquals("SAT_CODE_TAKEN", e.getCode());
            assertEquals(Set.of("satCode"), e.getFields().keySet());
        }
        assertEquals(2, guardados.get(1).getSatCode());
        // La SAT numera por contribuyente: otra empresa también tiene su número 1.
        assertEquals(1, servicio.create(2L, local(1, "Ajena", "01001", null)).satCode());
    }

    @Test
    void diceQueDatoFaltaYNoGuardaNada() {
        PlatformException e = assertThrows(PlatformException.class,
                () -> servicio.create(1L, new EstablishmentIn(null, null, null, null, null, null, null)));
        assertEquals(Set.of("satCode", "commercialName", "address", "postalCode", "municipality", "department"), e.getFields().keySet());
        for (int codigo : new int[] {0, 10000}) {
            assertEquals(Set.of("satCode"), campos(local(codigo, "Tienda", "01010", null)));
        }
        assertEquals(Set.of("postalCode"), campos(local(1, "Tienda", "1010", null)));
        assertEquals(Set.of("commercialName", "phone"), campos(local(1, "x".repeat(101), "01010", "1".repeat(41))));
        assertEquals(0, guardados.size());
    }

    @Test
    void noAlcanzaLosDeOtraEmpresa() {
        Long ajeno = servicio.create(2L, local(1, "Ajena", "01001", null)).id();
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(PlatformException.class,
                () -> servicio.update(1L, ajeno, local(1, "Mía", "01001", null))).getStatus());
        assertEquals("Ajena", guardados.getFirst().getCommercialName());
        assertEquals(HttpStatus.NOT_FOUND, assertThrows(PlatformException.class,
                () -> servicio.create(9L, local(1, "Nadie", "01001", null))).getStatus());
    }

    @Test
    void soloElDuenoLosCambia() {
        PlatformCompanyController api = new PlatformCompanyController(null, servicio);
        for (String rol : new String[] {"support", "viewer"}) {
            assertThrows(PlatformForbiddenException.class, () -> api.addEstablishment(1L, local(1, "Central", "01001", null), operador(rol)));
            assertThrows(PlatformForbiddenException.class, () -> api.updateEstablishment(1L, 1L, local(1, "Central", "01001", null), operador(rol)));
        }
        assertEquals(HttpStatus.CREATED, api.addEstablishment(1L, local(1, "Central", "01001", null), operador("owner")).status());
    }

    private Set<String> campos(EstablishmentIn in) {
        return assertThrows(PlatformException.class, () -> servicio.create(1L, in)).getFields().keySet();
    }

    private static EstablishmentIn local(int codigo, String nombre, String postal, String telefono) {
        return new EstablishmentIn(codigo, nombre, "5a avenida 1-10", telefono, postal, "Guatemala", "Guatemala");
    }

    private static Authentication operador(String rol) {
        return Authentication.build("1", Map.of("role", rol, "name", "Fernando"));
    }
}
