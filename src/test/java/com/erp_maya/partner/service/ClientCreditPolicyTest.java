package com.erp_maya.partner.service;

import com.erp_maya.authorization.service.AuthorizationGate;
import com.erp_maya.common.TenantContext;
import com.erp_maya.partner.domain.Client;
import com.erp_maya.partner.domain.ClientBalance;
import com.erp_maya.partner.repository.ClientBalanceRepository;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** El bloqueo y el límite de crédito frenan ventas; antes solo se veían en la ficha. */
class ClientCreditPolicyTest {

    private String alcance;                 // clients.blocked_scope
    private BigDecimal saldo = n("300");
    private AuthorizationGate.Operacion pedida;

    @Test
    void aUnBloqueadoNoSeLeVendeNadaSalvoQueLaEmpresaLoPermitaDeContado() {
        Client c = cliente("blocked", "0");
        assertTrue(falla(c, false, "10", null).contains("está bloqueado: no se le puede vender. "));
        alcance = "credit";
        assertDoesNotThrow(() -> politica().revisar(c, false, n("10"), null, "FAC-9"));
        assertTrue(falla(c, true, "10", null).contains("no se le puede vender al crédito"));
    }

    @Test
    void elLimiteSoloMiraElCreditoYSinLimiteNoFrena() {
        Client c = cliente("active", "1000");
        assertDoesNotThrow(() -> politica().revisar(c, false, n("9000"), null, "FAC-9"));
        assertDoesNotThrow(() -> politica().revisar(c, true, n("700"), null, "FAC-9"), "justo hasta el límite");
        assertDoesNotThrow(() -> politica().revisar(cliente("active", "0"), true, n("9000"), null, "FAC-9"));
        assertDoesNotThrow(() -> politica().revisar(null, true, n("9000"), null, "FAC-9"));
        assertEquals("Hotel quedaría debiendo Q 1000.01 y su límite de crédito es Q 1000.00. "
                + "Requiere autorización de Supervisor.", falla(c, true, "700.01", null));
    }

    @Test
    void laVentaPideSuAutorizacionConElClienteElMontoYLoQueUsariaDelLimite() {
        Client c = cliente("active", "1000");
        assertEquals(5L, politica().revisar(c, true, n("900"), 5L, "FAC-9"), "devuelve la que usó");
        assertEquals("credit_limit", pedida.tipo());
        assertEquals("clienteId", pedida.campo());
        assertEquals(29L, pedida.dueno());
        assertEquals("FAC-9", pedida.documento());
        assertEquals(0, n("900").compareTo(pedida.monto()));
        assertEquals(0, n("120").compareTo(pedida.porcentaje()), "cuenta los 300 que ya debe");
        assertNull(politica().revisar(c, true, n("700"), 5L, "FAC-9"), "no hizo falta: no la gasta");
    }

    @Test
    void elPorcentajeCuentaLoQueYaDebe() {
        assertEquals(0, n("150").compareTo(ClientCreditPolicy.porcentaje(n("500"), n("1000"), n("1000"))));
        assertNull(ClientCreditPolicy.porcentaje(n("500"), n("1000"), null));
    }

    private String falla(Client c, boolean credito, String total, Long auth) {
        return assertThrows(IllegalStateException.class, () -> politica().revisar(c, credito, n(total), auth, "FAC-9")).getMessage();
    }

    private static Client cliente(String estado, String limite) {
        Client c = new Client();
        c.setId(29L);
        c.setName("Hotel");
        c.setStatus(estado);
        c.setCreditLimit(n(limite));
        return c;
    }

    private ClientCreditPolicy politica() {
        ClientBalance b = new ClientBalance() {
            @Override public BigDecimal getBalance() { return saldo; }
        };
        CompanySetting s = new CompanySetting();
        s.setSettingValue(alcance);
        return new ClientCreditPolicy(
                repo(ClientBalanceRepository.class, Optional.of(b)),
                repo(CompanySettingRepository.class, alcance == null ? Optional.empty() : Optional.of(s)),
                new AuthorizationGate(null, null, null, null) {
                    @Override
                    public Long exigir(Operacion op, Long autorizacion, UnaryOperator<String> falta) {
                        pedida = op;
                        if (op.porcentaje().compareTo(n("100")) <= 0) return null;
                        if (autorizacion == null) throw new IllegalStateException(falta.apply("Supervisor"));
                        return autorizacion;
                    }
                },
                new TenantContext() {
                    @Override public Long getCompanyId() { return 7L; }
                });
    }

    @SuppressWarnings("unchecked")
    private static <T> T repo(Class<T> tipo, Object respuesta) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, a) -> respuesta);
    }

    private static BigDecimal n(String v) { return new BigDecimal(v); }
}
