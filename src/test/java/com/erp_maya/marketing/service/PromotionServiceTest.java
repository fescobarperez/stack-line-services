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
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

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

    private static PromotionService servicio() {
        List<Promotion> promociones = List.of(promocion(1L, "2x1"), promocion(2L, "Sin usar"));
        PromotionRepository repo = falso(PromotionRepository.class, (metodo, args) -> switch (metodo) {
            case "findByCompanyId" -> promociones;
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
