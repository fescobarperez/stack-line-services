package com.erp_maya.payable.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SupplierInvoiceRulesTest {

    private static void reparte(String mercaderia, String gasto, String base, String pendiente, boolean cierra) {
        SupplierInvoiceRules.Split r = SupplierInvoiceRules.split(new BigDecimal(base),
                pendiente == null ? null : new BigDecimal(pendiente), new BigDecimal("0.05"), cierra);
        assertEquals(0, new BigDecimal(mercaderia).compareTo(r.merchandise()), "mercadería " + r.merchandise());
        assertEquals(0, new BigDecimal(gasto).compareTo(r.expense()), "gasto " + r.expense());
        // Pase lo que pase, las dos partes suman la base: si no, la partida no cuadraría.
        assertEquals(0, new BigDecimal(base).compareTo(r.merchandise().add(r.expense())));
    }

    @Test
    void sinOrdenTodoEsGasto() {
        reparte("0", "100", "100", null, false);
        reparte("0", "100", "100", "0", true);
    }

    @Test
    void laFacturaDeLoPedidoSaldaLaMercaderia() {
        reparte("100", "0", "100", "100", false);
    }

    @Test
    void loQuePasaDeLoPedidoEsGasto() {
        reparte("100", "15", "115", "100", false);
    }

    @Test
    void unaFacturaParcialDejaElRestoPendiente() {
        reparte("60", "0", "60", "100", false);
    }

    @Test
    void siNoVieneOtraFacturaLaDiferenciaSeSalda() {
        reparte("100", "-10", "90", "100", true);
    }

    @Test
    void unaDiferenciaDeRedondeoNoQuedaPendiente() {
        reparte("100", "-0.03", "99.97", "100", false);
    }
}
