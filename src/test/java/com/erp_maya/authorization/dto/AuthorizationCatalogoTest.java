package com.erp_maya.authorization.dto;

import com.erp_maya.authorization.domain.AuthorizationLevel;
import com.erp_maya.authorization.domain.AuthorizationRule;
import com.erp_maya.authorization.domain.AuthorizationType;
import io.micronaut.serde.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lo que devuelve /api/authorization-config tiene que poder escribirse en JSON:
 * las entidades no pueden, y Usuarios se quedaba sin niveles que asignar.
 */
class AuthorizationCatalogoTest {

    private final ObjectMapper json = ObjectMapper.getDefault();

    private static AuthorizationLevel supervisor() {
        AuthorizationLevel l = new AuthorizationLevel();
        l.setId(6L);
        l.setCompanyId(1L);
        l.setCode("supervisor");
        l.setName("Supervisor");
        l.setRank((short) 1);
        return l;
    }

    @Test
    void losNivelesSeEscribenEnJson() throws IOException {
        assertEquals("{\"id\":6,\"code\":\"supervisor\",\"name\":\"Supervisor\",\"rank\":1}",
                json.writeValueAsString(AuthorizationDtos.LevelResponse.of(supervisor())));
    }

    @Test
    void laEntidadSolaNoSePuedeEscribir() {
        assertThrows(Exception.class, () -> json.writeValueAsString(supervisor()));
    }

    @Test
    void tiposYReglasTambien() throws IOException {
        AuthorizationType t = new AuthorizationType();
        t.setId(2L);
        t.setCode("tino_operation");
        t.setName("Operación de TINO");
        assertTrue(json.writeValueAsString(AuthorizationDtos.TypeResponse.of(t)).contains("\"code\":\"tino_operation\""));

        AuthorizationRule r = new AuthorizationRule();
        r.setId(3L);
        r.setTypeId(2L);
        r.setUnit("percent");
        r.setMinValue(new BigDecimal("100"));
        r.setLevelId(6L);
        String regla = json.writeValueAsString(AuthorizationDtos.RuleResponse.of(r));
        assertTrue(regla.contains("\"typeId\":2") && regla.contains("\"levelId\":6"), regla);
    }
}
