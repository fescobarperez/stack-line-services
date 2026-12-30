package com.erp_maya.pos;

import com.erp_maya.pos.domain.CashCount;
import com.erp_maya.pos.dto.CashRegisterDtos;
import com.erp_maya.pos.service.CashRegisterService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** El conteo de billetes y monedas viaja en una columna JSONB: que se lea igual que se guardó. */
@EnabledIfEnvironmentVariable(named = "ERP_TEST_DB_URL", matches = "jdbc:postgresql://[^/]+/prueba_.*")
class ConteoAlCerrarDbTest extends CajaConBase {

    @Test
    void el_corte_recuerda_con_que_se_cerro() {
        List<CashCount> conteo = List.of(new CashCount(CashCount.BILLETE, new BigDecimal("20"), 2), new CashCount(CashCount.MONEDA, new BigDecimal("0.25"), 3));
        assertThrows(IllegalStateException.class, () -> cerrar("41", conteo));
        assertNull(leer().cashCount());
        assertEquals("open", leer().status());

        cerrar("40.75", conteo);
        assertEquals(conteo, leer().cashCount());
        assertEquals("closed", leer().status());
        assertEquals(conteo, en(() -> ctx.getBean(CashRegisterService.class).list("closed")).getFirst().cashCount());
    }

    private static CashRegisterDtos.Response leer() {
        return en(() -> ctx.getBean(CashRegisterService.class).get(turno));
    }

    private static void cerrar(String contado, List<CashCount> conteo) {
        en(() -> ctx.getBean(CashRegisterService.class).close(turno, new CashRegisterDtos.CloseRequest(new BigDecimal(contado), conteo)));
    }
}
