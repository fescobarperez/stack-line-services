package com.erp_maya.marketing.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.marketing.domain.Promotion;
import com.erp_maya.marketing.domain.PromotionUsage;
import com.erp_maya.marketing.dto.PromotionDtos;
import com.erp_maya.marketing.repository.PromotionRepository;
import com.erp_maya.marketing.repository.PromotionUsageRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Singleton
public class PromotionService {

    private static final ZoneId ZONE = ZoneId.systemDefault();
    private static final String ACTIVA = "active";
    private static final String PROGRAMADA = "scheduled";
    private static final String VENCIDA = "expired";
    /** Lo que cabe en promotions.product. */
    private static final int MAX_PRODUCTO = 200;

    private final PromotionRepository repository;
    private final PromotionUsageRepository usages;
    private final TenantContext tenant;

    public PromotionService(PromotionRepository repository, PromotionUsageRepository usages, TenantContext tenant) {
        this.repository = repository;
        this.usages = usages;
        this.tenant = tenant;
    }

    @Transactional
    public List<PromotionDtos.Response> list() {
        Map<Long, Metrics> metrics = metrics();
        return repository.findByCompanyId(tenant.getCompanyId()).stream()
                .map(p -> toResponse(p, metrics.get(p.getId()))).toList();
    }

    @Transactional
    public PromotionDtos.Response get(Long id) {
        return toResponse(find(id), metrics().get(id));
    }

    @Transactional
    public PromotionDtos.Response create(PromotionDtos.Request req) {
        Promotion p = new Promotion();
        p.setCompanyId(tenant.getCompanyId());
        apply(p, req);
        return toResponse(repository.save(p), null);
    }

    @Transactional
    public PromotionDtos.Response update(Long id, PromotionDtos.Request req) {
        Promotion p = find(id);
        apply(p, req);
        return toResponse(repository.update(p), metrics().get(id));
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(find(id));
    }

    /** Registra una aplicación de la promoción (tracking desde POS u otro origen). */
    @Transactional
    public PromotionDtos.Response registerUsage(Long id, PromotionDtos.UsageRequest req) {
        Promotion p = find(id);
        usages.save(new PromotionUsage(tenant.getCompanyId(), p.getId(),
                req.saleId(), req.amountSaved(), req.reference()));
        return toResponse(p, metrics().get(id));
    }

    /** Uso de una promoción: lo acumulado y lo del mes. */
    private record Metrics(int uses, BigDecimal savings, int tickets, int usesMonth, int usesPrevMonth) {}

    /**
     * Desde cuándo cuenta el mes en curso y qué tramo del anterior se le compara: los mismos
     * días transcurridos. Contra el mes anterior completo, a principios de mes todo parecería caída.
     */
    record MonthCutoffs(Instant month, Instant prevMonth, Instant prevCutoff) {
        static MonthCutoffs at(ZonedDateTime now) {
            ZonedDateTime month = now.toLocalDate().withDayOfMonth(1).atStartOfDay(now.getZone());
            return new MonthCutoffs(month.toInstant(), month.minusMonths(1).toInstant(), now.minusMonths(1).toInstant());
        }
    }

    /** Métricas por promoción; las que nunca se han usado no aparecen. */
    private Map<Long, Metrics> metrics() {
        MonthCutoffs c = MonthCutoffs.at(ZonedDateTime.now(ZONE));
        Map<Long, Metrics> byPromotion = new HashMap<>();
        for (Object[] r : usages.aggregateByPromotion(tenant.getCompanyId(), c.month(), c.prevMonth(), c.prevCutoff())) {
            byPromotion.put(((Number) r[0]).longValue(), new Metrics(((Number) r[1]).intValue(), (BigDecimal) r[2],
                    ((Number) r[3]).intValue(), ((Number) r[4]).intValue(), ((Number) r[5]).intValue()));
        }
        return byPromotion;
    }

    private void apply(Promotion p, PromotionDtos.Request req) {
        p.setName(req.name());
        p.setPromoType(req.promoType());
        p.setStatus(guardado(req.status()));
        p.setValue(req.value());
        p.setCategory(req.category());
        p.setProduct(req.product());
        p.setClientType(req.clientType());
        p.setBranches(req.branches());
        p.setDays(req.days());
        p.setHoraInicio(req.horaInicio());
        p.setHoraFin(req.horaFin());
        p.setMinCompra(req.minCompra());
        p.setNxmN(req.nxmN());
        p.setNxmM(req.nxmM());
        p.setDateStart(req.dateStart());
        p.setDateEnd(req.dateEnd());
        p.setDescription(req.description());
        if (p.getProduct() != null && p.getProduct().length() > MAX_PRODUCTO)
            throw new IllegalStateException("Son demasiados productos para un combo. Quita alguno.");
        // Pausada puede quedar a medias: si no, una mal armada no se podría ni pausar.
        if (ACTIVA.equals(p.getStatus())) comprobar(p);
    }

    /** Se guarda si está activa o pausada; «programada» y «vencida» las dice la fecha. */
    private static String guardado(String estado) {
        return estado == null || PROGRAMADA.equals(estado) || VENCIDA.equals(estado) ? ACTIVA : estado;
    }

    /** En qué está la promoción ese día: la vencida lo está aunque se haya pausado. */
    static String estadoAl(Promotion p, LocalDate dia) {
        if (p.getDateEnd() != null && dia.isAfter(p.getDateEnd())) return VENCIDA;
        boolean porEmpezar = p.getDateStart() != null && dia.isBefore(p.getDateStart());
        return porEmpezar && ACTIVA.equals(p.getStatus()) ? PROGRAMADA : p.getStatus();
    }

    /** Lo que haría que la caja nunca la aplique, o que rebaje lo que nadie quiso. */
    private static void comprobar(Promotion p) {
        boolean conProducto = p.getProduct() != null && !p.getProduct().isBlank();
        boolean conCategoria = p.getCategory() != null && !p.getCategory().isBlank();
        switch (String.valueOf(p.getPromoType())) {
            case "nxm" -> {
                if (!PromotionEngineService.nxmValido(p))
                    throw new IllegalStateException("Se tiene que llevar más de lo que se paga: en un 3x2 se llevan 3 y se pagan 2.");
                if (!conProducto && !conCategoria)
                    throw new IllegalStateException("Elige la categoría o el producto que lleva la promoción.");
            }
            case "precio_esp" -> {
                if (!conProducto) throw new IllegalStateException("Elige el producto que lleva el precio especial.");
            }
            case "combo" -> {
                if (!conProducto) throw new IllegalStateException("Elige los productos del combo.");
            }
            default -> { }
        }
        if (p.getDateStart() != null && p.getDateEnd() != null && p.getDateEnd().isBefore(p.getDateStart()))
            throw new IllegalStateException("La promoción termina antes de empezar. Revisa las fechas.");
    }

    private Promotion find(Long id) {
        return repository.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Promoción " + id + " no encontrada"));
    }

    private static PromotionDtos.Response toResponse(Promotion p, Metrics metrics) {
        Metrics m = metrics != null ? metrics : new Metrics(0, BigDecimal.ZERO, 0, 0, 0);
        return new PromotionDtos.Response(p.getId(), p.getName(), p.getPromoType(), estadoAl(p, LocalDate.now(ZONE)),
                p.getValue(), p.getCategory(), p.getProduct(), p.getClientType(), p.getBranches(),
                p.getDays(), p.getHoraInicio(), p.getHoraFin(), p.getMinCompra(),
                p.getNxmN(), p.getNxmM(), p.getDateStart(), p.getDateEnd(), p.getDescription(),
                m.uses(), m.savings(), m.tickets(), m.usesMonth(), m.usesPrevMonth());
    }
}
