package com.erp_maya.partner.service;

import static org.junit.jupiter.api.Assertions.assertThrows;
import com.erp_maya.partner.repository.ClientRepository;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.common.TenantContext;
import java.util.Optional;
import java.util.Set;
import java.util.List;
import java.time.LocalDate;
import java.lang.reflect.Proxy;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.dto.ClientDtos;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Editar un cliente no debe borrar su saldo inicial. */
class ClientServiceTest {

    private static ClientDtos.Request request(BigDecimal openingBalance) {
        return new ClientDtos.Request("Ana", "CF", "CF", null, null, null,
                BigDecimal.ZERO, 0, openingBalance, "active");
    }

    @Test
    void editarSinSaldoInicialConservaElQueTenia() {
        Client c = new Client();
        c.setOpeningBalance(new BigDecimal("150.00"));
        ClientService.apply(c, request(null));
        assertEquals(new BigDecimal("150.00"), c.getOpeningBalance());
    }

    @Test
    void elSaldoInicialCambiaSoloSiSeManda() {
        Client c = new Client();
        c.setOpeningBalance(new BigDecimal("150.00"));
        ClientService.apply(c, request(new BigDecimal("80.00")));
        assertEquals(new BigDecimal("80.00"), c.getOpeningBalance());
    }

    @Test
    void unClienteNuevoArrancaEnCero() {
        Client c = new Client();
        ClientService.apply(c, request(null));
        assertEquals(BigDecimal.ZERO, c.getOpeningBalance());
    }

    // La búsqueda del POS dice «nombre o NIT»: el NIT se teclea sin guion y
    // en la ficha puede estar con guion o espacios.
    @Test
    void buscarUnNitLoNormaliza() {
        var p = ClientService.patronesBusqueda(" 9116931-3 ");
        assertEquals("%91169313%", p.nit());
        assertEquals("%9116931-3%", p.nombre());
    }

    @Test
    void laKDelNitSeBuscaEnMayuscula() {
        assertEquals("%576937K%", ClientService.patronesBusqueda("576937-k").nit());
    }

    @Test
    void unNombreNoBuscaEnLosNit() {
        var p = ClientService.patronesBusqueda("Juan Pérez");
        assertNull(p.nit());
        assertEquals("%juan pérez%", p.nombre());
        assertNull(ClientService.patronesBusqueda("C/F").nit());
    }

    // ── NIT repetido ──

    private static Client ficha(Long id, String nombre, String nit) {
        Client c = new Client();
        c.setId(id);
        c.setName(nombre);
        c.setNit(nit);
        return c;
    }

    private static ClientDtos.Request con(String nit) {
        return new ClientDtos.Request("Nuevo", nit, null, null, null, null, null, null, null, null);
    }

    /** `existentes` ya comparten el NIT que se busca; guarda lo que se registre. */
    private static ClientService servicio(List<Client> existentes, Client propio) {
        ClientRepository repo = (ClientRepository) Proxy.newProxyInstance(ClientRepository.class.getClassLoader(),
                new Class<?>[]{ClientRepository.class}, (p, m, a) -> switch (m.getName()) {
                    case "conNit" -> {
                        assertEquals("91169313", a[1]);
                        yield existentes;
                    }
                    case "findByIdAndCompanyId" -> Optional.of(propio);
                    case "save", "update" -> {
                        if (((Client) a[0]).getId() == null) ((Client) a[0]).setId(99L);
                        yield a[0];
                    }
                    default -> throw new AssertionError(m.getName());
                });
        ClientBalanceRepository saldos = (ClientBalanceRepository) Proxy.newProxyInstance(
                ClientBalanceRepository.class.getClassLoader(), new Class<?>[]{ClientBalanceRepository.class},
                (p, m, a) -> Optional.empty());
        return new ClientService(repo, saldos, null, null, new TenantContext() {
            @Override public Long getCompanyId() { return 7L; }
        });
    }

    @Test
    void noSeRegistraDosVecesElMismoNit() {
        ClientService s = servicio(List.of(ficha(1L, "Hotel Las Flores", "9116931-3")), null);
        String error = assertThrows(IllegalStateException.class, () -> s.create(con("9116 9313"), Set.of())).getMessage();
        assertEquals("Ya hay un cliente con el NIT 9116 9313: Hotel Las Flores.", error);
        assertEquals(99L, s.createForPatient(con("91169313")).id(), "los hermanos comparten el NIT de quien paga");
    }

    @Test
    void consumidorFinalNoEsUnNitRepetido() {
        ClientService s = servicio(List.of(ficha(1L, "x", "CF")), null);
        for (String cf : new String[]{"CF", "C/F", "c.f.", "", null}) assertEquals(99L, s.create(con(cf), Set.of()).id());
    }

    @Test
    void unRepetidoDeAntesSeSiguePudiendoEditarSinTocarSuNit() {
        Client propio = ficha(2L, "Hotel (copia)", "91169313");
        ClientService s = servicio(List.of(ficha(1L, "Hotel", "9116931-3"), propio), propio);
        assertEquals("Nuevo", s.update(2L, con("9116931-3"), Set.of()).name());
        propio.setNit("CF");
        assertThrows(IllegalStateException.class, () -> s.update(2L, con("9116931-3"), Set.of()));
    }

    // ── Lo que no viene se conserva ──

    @Test
    void editarDesdeLaFichaDelPacienteNoBorraElCreditoNiDesbloquea() {
        Client c = ficha(1L, "Ana", "CF");
        c.setClientType("empresa");
        c.setCreditLimit(new BigDecimal("5000"));
        c.setPaymentTerms(30);
        c.setStatus("blocked");
        c.setNotes("Pide factura con orden de compra");
        ClientService.apply(c, con("CF"));
        assertEquals("empresa", c.getClientType());
        assertEquals(new BigDecimal("5000"), c.getCreditLimit());
        assertEquals(30, c.getPaymentTerms());
        assertEquals("blocked", c.getStatus());
        assertEquals("Pide factura con orden de compra", c.getNotes());
    }

    @Test
    void lasNotasYElNacimientoSeGuardanYSePuedenBorrar() {
        Client c = new Client();
        ClientService.apply(c, new ClientDtos.Request("Ana", "CF", null, null, null, null, null, null, null, null,
                "  Llamar por la tarde ", "1990-05-17"));
        assertEquals("Llamar por la tarde", c.getNotes());
        assertEquals(LocalDate.of(1990, 5, 17), c.getBirthDate());
        ClientService.apply(c, new ClientDtos.Request("Ana", "CF", null, null, null, null, null, null, null, null, "", ""));
        assertNull(c.getNotes());
        assertNull(c.getBirthDate());
        assertThrows(IllegalStateException.class, () -> ClientService.apply(c, new ClientDtos.Request("Ana", "CF", null,
                null, null, null, null, null, null, "vip")));
    }
}
