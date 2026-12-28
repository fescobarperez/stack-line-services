package com.erp_maya.security.service;

import com.erp_maya.security.domain.User;
import com.erp_maya.security.dto.UserDtos;
import com.erp_maya.security.repository.UserRepository;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static com.erp_maya.accounting.LibroDePrueba.deLaEmpresa;
import static com.erp_maya.accounting.LibroDePrueba.falso;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** La contraseña que pone el administrador cumple la misma regla que la que elige cada quien. */
class UserPasswordTest {

    @Test
    void unaContrasenaDebilNoSeGuarda() {
        User u = new User();
        u.setStatus("active");
        u.setPasswordHash("la-de-antes");
        UserService servicio = new UserService(falso(UserRepository.class, Map.of("findByIdAndCompanyId", a -> Optional.of(u))),
                null, null, null, null, null, deLaEmpresa(), null);
        for (String debil : new String[]{"abc123", "solamenteletras", "1234567890"}) {
            String e = assertThrows(IllegalStateException.class, () -> servicio.update(2L,
                    new UserDtos.Request("Ana", null, debil, null, null, "active", null, null, null, null, null, null))).getMessage();
            assertTrue(e.contains("Mínimo 8 caracteres, con letras y números"), e);
        }
        assertEquals("la-de-antes", u.getPasswordHash());
    }
}
