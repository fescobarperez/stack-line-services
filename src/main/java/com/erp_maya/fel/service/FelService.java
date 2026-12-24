package com.erp_maya.fel.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.fel.domain.FelDocument;
import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.repository.FelDocumentRepository;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.repository.SaleRepository;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Facturación Electrónica. La certificación ante SAT está SIMULADA (genera UUID
 * y número de autorización locales); aquí se integraría el certificador real.
 */
@Singleton
public class FelService {

    private final FelDocumentRepository documents;
    private final SaleRepository sales;
    private final TenantContext tenant;
    private final SubscriptionService subscription;

    public FelService(FelDocumentRepository documents, SaleRepository sales, TenantContext tenant,
                      SubscriptionService subscription) {
        this.subscription = subscription;
        this.documents = documents;
        this.sales = sales;
        this.tenant = tenant;
    }

    /**
     * Cómo se certifica: hoy siempre simulado, aunque la empresa tenga su certificador configurado
     * (solo se usa para consultar NIT). Cuando {@link #certify} llame al certificador real, aquí se
     * decide por empresa; la barra superior de maya-ui muestra lo que esto diga.
     */
    public String modo() {
        return FelSettingsService.SIMULADO;
    }

    @Transactional
    public Page<FelDtos.Response> list(Pageable pageable) {
        return documents.findByCompanyIdOrderByIdDesc(tenant.getCompanyId(), pageable)
                .map(FelService::toResponse);
    }

    @Transactional
    public FelDtos.Response get(Long id) {
        return toResponse(documents.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("DTE " + id + " no encontrado")));
    }

    @Transactional
    public FelDtos.Response certify(FelDtos.CertifyRequest req) {
        Long companyId = tenant.getCompanyId();
        // Límite de documentos FEL del mes del plan (409 LIMIT_REACHED).
        subscription.checkFel(companyId);
        Sale sale = sales.findByIdAndCompanyId(req.saleId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Venta " + req.saleId() + " no encontrada"));
        if ("cancelled".equalsIgnoreCase(sale.getStatus())) {
            throw new IllegalStateException("La venta " + sale.getDocNumber() + " está anulada; no se certifica.");
        }
        // Un mismo documento certificado dos veces son dos facturas ante la SAT.
        boolean yaCertificada = documents.findBySaleIdAndCompanyIdOrderByIdDesc(sale.getId(), companyId).stream()
                .anyMatch(d -> "autorizado".equalsIgnoreCase(d.getStatus()));
        if (yaCertificada) {
            throw new IllegalStateException("La venta " + sale.getDocNumber() + " ya tiene un DTE certificado.");
        }

        FelDocument dte = new FelDocument();
        dte.setCompanyId(companyId);
        dte.setSale(sale);
        dte.setDteType(req.dteType() != null ? req.dteType() : "FACT");
        dte.setSeries(req.series() != null ? req.series() : "A");
        dte.setNumber(String.valueOf(Instant.now().toEpochMilli() % 1_000_000));
        dte.setReceptorName(sale.getClient() != null ? sale.getClient().getName() : "Consumidor Final");
        dte.setReceptorNit(sale.getClient() != null && sale.getClient().getNit() != null
                ? sale.getClient().getNit() : "CF");
        dte.setTaxableAmount(sale.getSubtotal() != null ? sale.getSubtotal() : BigDecimal.ZERO);
        dte.setExemptAmount(BigDecimal.ZERO);
        dte.setTax(sale.getTax() != null ? sale.getTax() : BigDecimal.ZERO);
        dte.setTotal(sale.getTotal() != null ? sale.getTotal() : BigDecimal.ZERO);
        // Simulación de la respuesta del certificador SAT.
        dte.setUuid(UUID.randomUUID().toString());
        dte.setAuthorizationNumber(UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase());
        dte.setStatus("autorizado");
        dte.setIssuedAt(Instant.now());
        dte.setCertifiedAt(Instant.now());
        return toResponse(documents.save(dte));
    }

    /**
     * Anula ante la SAT los DTE vigentes de una venta. Simulado, igual que la
     * certificación: cuando se integre el certificador real, aquí va su
     * llamada de anulación.
     */
    @Transactional
    public void anularDeVenta(Sale sale, String motivo) {
        Long companyId = tenant.getCompanyId();
        for (FelDocument d : documents.findBySaleIdAndCompanyIdOrderByIdDesc(sale.getId(), companyId)) {
            if (!"autorizado".equalsIgnoreCase(d.getStatus())) continue;
            d.setStatus("anulado");
            d.setAnnulledAt(Instant.now());
            d.setAnnulReason(motivo);
            documents.update(d);
        }
    }

    private static FelDtos.Response toResponse(FelDocument d) {
        return new FelDtos.Response(d.getId(),
                d.getSale() != null ? d.getSale().getId() : null,
                d.getDteType(), d.getSeries(), d.getNumber(), d.getUuid(), d.getAuthorizationNumber(),
                d.getReceptorName(), d.getReceptorNit(), d.getTaxableAmount(), d.getExemptAmount(),
                d.getTax(), d.getTotal(), d.getStatus(), d.getIssuedAt(), d.getCertifiedAt(),
                d.getAnnulledAt(), d.getAnnulReason());
    }
}
