package com.erp_maya.marketing.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.marketing.domain.Promotion;
import com.erp_maya.marketing.dto.PromotionDtos;
import com.erp_maya.marketing.repository.PromotionRepository;
import com.erp_maya.marketing.repository.PromotionUsageRepository;
import com.erp_maya.marketing.service.PromotionService.MonthCutoffs;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Los usos de una promoción: el acumulado y los del mes contra el anterior. */
class PromotionServiceTest {

    private static final ZoneId GUATEMALA = ZoneId.of("America/Guatemala");

    @Test
    void comparaLosMismosDiasDelMesAnterior() {
        MonthCutoffs c = MonthCutoffs.at(ZonedDateTime.of(2026, 12, 23, 14, 30, 0, 0, GUATEMALA));
        assertEquals(Instant.parse("2026-12-01T06:00:00Z"), c.month());
        assertEquals(Instant.parse("2026-11-01T06:00:00Z"), c.prevMonth());
        assertEquals(Instant.parse("2026-11-23T20:30:00Z"), c.prevCutoff());
    }

    @Test
    void enEneroElAnteriorEsDiciembreYElDia31SeAjusta() {
        assertEquals(Instant.parse("2026-12-01T06:00:00Z"),
                MonthCutoffs.at(ZonedDateTime.of(2027, 1, 5, 8, 0, 0, 0, GUATEMALA)).prevMonth());
        assertEquals(Instant.parse("2026-02-28T16:00:00Z"),
                MonthCutoffs.at(ZonedDateTime.of(2026, 3, 31, 10, 0, 0, 0, GUATEMALA)).prevCutoff());
    }

    @Test
    void cadaPromocionLlevaSusUsosYLaQueNoSeHaUsadoVaEnCero() {
        List<PromotionDtos.Response> r = servicio().list();
        assertEquals(40, r.get(0).uses());
        assertEquals(new BigDecimal("125.50"), r.get(0).savings());
        assertEquals(31, r.get(0).tickets());
        assertEquals(12, r.get(0).usesMonth());
        assertEquals(8, r.get(0).usesPrevMonth());

        assertEquals(0, r.get(1).uses());
        assertEquals(BigDecimal.ZERO, r.get(1).savings());
        assertEquals(0, r.get(1).usesMonth());
        assertEquals(0, r.get(1).usesPrevMonth());
    }

    @Test
    void elDetalleTraeLasMismasCifrasQueLaLista() {
        assertEquals(servicio().list().get(0), servicio().get(1L));
    }

    @Test
    void laFechaDiceSiEstaProgramadaOVencida() {
        LocalDate hoy = LocalDate.of(2026, 12, 27);
        Promotion p = promocion(3L, "Navidad");
        assertEquals("active", PromotionService.estadoAl(p, hoy), "sin fechas");
        p.setDateStart(hoy);
        p.setDateEnd(hoy);
        assertEquals("active", PromotionService.estadoAl(p, hoy), "el primer y el último día cuentan");
        assertEquals("scheduled", PromotionService.estadoAl(p, hoy.minusDays(1)));
        assertEquals("expired", PromotionService.estadoAl(p, hoy.plusDays(1)));
        p.setStatus("paused");
        assertEquals("paused", PromotionService.estadoAl(p, hoy.minusDays(1)), "pausada antes de empezar");
        assertEquals("expired", PromotionService.estadoAl(p, hoy.plusDays(1)));
    }

    @Test
    void alAlargarUnaVencidaVuelveAEstarActiva() {
        LocalDate hoy = LocalDate.now();
        assertEquals("active", guardar("pct_desc", "expired", null, null, null, hoy.minusDays(9), hoy.plusDays(9)).status());
        assertEquals("scheduled", guardar("pct_desc", "scheduled", null, null, null, hoy.plusDays(1), hoy.plusDays(9)).status());
        assertEquals("expired", guardar("pct_desc", null, null, null, null, hoy.minusDays(9), hoy.minusDays(1)).status());
        assertEquals("paused", guardar("pct_desc", "paused", null, null, null, null, null).status());
    }

    @Test
    void noSeActivaLaQueLaCajaNoPodriaAplicar() {
        LocalDate hoy = LocalDate.now();
        String estado = "active";
        assertThrows(IllegalStateException.class, () -> guardar("nxm", estado, "Café", 2, 2, null, null));
        assertThrows(IllegalStateException.class, () -> guardar("nxm", estado, "Café", null, null, null, null));
        assertThrows(IllegalStateException.class, () -> guardar("nxm", estado, " ", 3, 2, null, null));
        assertThrows(IllegalStateException.class, () -> guardar("precio_esp", estado, null, null, null, null, null));
        assertThrows(IllegalStateException.class, () -> guardar("combo", null, null, null, null, null, null));
        assertThrows(IllegalStateException.class, () -> guardar("pct_desc", estado, null, null, null, hoy, hoy.minusDays(1)));
        assertThrows(IllegalStateException.class, () -> guardar("combo", "paused", "x".repeat(201), null, null, null, null));
        assertEquals("active", guardar("nxm", estado, "Café", 3, 2, null, null).status());
        assertEquals("paused", guardar("nxm", "paused", null, 2, 2, null, null).status(), "una mal armada sí se puede pausar");
    }

    private static PromotionDtos.Response guardar(String tipo, String estado, String producto, Integer n, Integer m,
                                                  LocalDate desde, LocalDate hasta) {
        return servicio().update(1L, new PromotionDtos.Request("Prueba", tipo, estado, BigDecimal.TEN, null, producto,
                "Todos", "Todas", null, null, null, null, n, m, desde, hasta, null));
    }

    private static PromotionService servicio() {
        List<Promotion> promociones = List.of(promocion(1L, "2x1"), promocion(2L, "Sin usar"));
        PromotionRepository repo = falso(PromotionRepository.class, (metodo, args) -> switch (metodo) {
            case "findByCompanyId" -> promociones;
            case "update" -> args[0];
            case "findByIdAndCompanyId" -> promociones.stream().filter(p -> p.getId().equals(args[0])).findFirst();
            default -> Optional.empty();
        });
        PromotionUsageRepository usos = falso(PromotionUsageRepository.class, (metodo, args) ->
                List.<Object[]>of(new Object[]{1L, 40L, new BigDecimal("125.50"), 31L, 12L, 8L}));
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        return new PromotionService(repo, usos, tenant);
    }

    private static Promotion promocion(Long id, String nombre) {
        Promotion p = new Promotion();
        p.setId(id);
        p.setName(nombre);
        return p;
    }

    private interface Respuesta { Object de(String metodo, Object[] args); }

    private static <T> T falso(Class<T> tipo, Respuesta r) {
        return tipo.cast(Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo},
                (proxy, metodo, args) -> r.de(metodo.getName(), args)));
    }
}
