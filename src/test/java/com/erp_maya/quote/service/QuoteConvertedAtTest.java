package com.erp_maya.quote.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.project.repository.ProjectQuoteRepository;
import com.erp_maya.quote.domain.Quote;
import com.erp_maya.quote.dto.QuoteDtos;
import com.erp_maya.quote.repository.QuoteHistoryRepository;
import com.erp_maya.quote.repository.QuoteRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

/** «Convertidas · Este mes» se cuenta con la fecha en que cada una se convirtió. */
class QuoteConvertedAtTest {

    private final Quote cotizacion = new Quote();
    private final QuoteService servicio = servicio();

    @Test
    void guardaCuandoSeConvirtioYNoLaMueveDespues() {
        assertNull(pasarA("aprobada").convertedAt());
        assertNotNull(pasarA("convertida").convertedAt());

        Instant octubre = Instant.parse("2026-10-20T21:55:32Z");
        cotizacion.setConvertedAt(octubre);
        assertEquals(octubre, pasarA("convertida").convertedAt(), "marcarla otra vez no la pasa a este mes");
        assertNull(pasarA("aprobada").convertedAt(), "si vuelve atrás, ya no está convertida");
    }

    private QuoteDtos.Response pasarA(String estado) {
        return servicio.updateStatus(1L, new QuoteDtos.StatusRequest(estado, "Convertida a venta", "Ana"));
    }

    private QuoteService servicio() {
        cotizacion.setId(1L);
        cotizacion.setPartyType("client");
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        return new QuoteService(falso(QuoteRepository.class), falso(QuoteHistoryRepository.class), null, null, null,
                falso(ProjectQuoteRepository.class), null, tenant, null, null, null, null, null, null, null, null, null);
    }

    @SuppressWarnings("unchecked")
    private <T> T falso(Class<T> tipo) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> switch (m.getName()) {
            case "findByIdAndCompanyId" -> Optional.of(cotizacion);
            case "findByCompanyIdAndQuoteId" -> Optional.empty();
            case "findByQuoteIdOrderByCreatedAtAsc" -> List.of();
            case "update", "save" -> args[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }
}
