package com.erp_maya.fel.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.fel.domain.FelDocument;
import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.repository.FelDocumentRepository;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.repository.SaleRepository;
import io.micronaut.context.event.ApplicationEventPublisher;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Page;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;

/**
 * Facturación electrónica: el DTE de cada venta y de cada nota.
 *
 * Con la certificación activa (consola), el DTE se guarda «pendiente» junto con la venta y lo envía
 * {@link FelEmission} al confirmarse: si el certificador no responde, la venta ya está hecha y el DTE sale
 * después. Sin activarla se simula, como siempre: se autoriza aquí mismo con números inventados.
 *
 * Al anular es al revés: primero el certificador y después el ERP. Una venta anulada aquí con su factura
 * vigente en la SAT es peor que una que no se dejó anular.
 */
@Singleton
public class FelService {

    /** Lo que el certificador recibe hoy del ERP; los demás llevan otros complementos o retenciones. */
    private static final Set<String> CERTIFICABLES = Set.of("FACT", "NCRE", "NDEB");
    /** Si al confirmarse la venta no salió (se apagó el ERP), lo toma el ciclo de reintentos. */
    private static final Duration GRACIA = Duration.ofSeconds(20);
    private static final int MAXIMO_MOTIVO = 255;

    private final FelDocumentRepository documents;
    private final SaleRepository sales;
    private final TenantContext tenant;
    private final SubscriptionService subscription;
    private final FelSettingsService settings;
    private final FelOutbox bandeja;
    private final FelEmission emision;
    private final ApplicationEventPublisher<FelJobs.PorCertificar> eventos;

    public FelService(FelDocumentRepository documents, SaleRepository sales, TenantContext tenant,
                      SubscriptionService subscription, FelSettingsService settings, FelOutbox bandeja,
                      FelEmission emision, ApplicationEventPublisher<FelJobs.PorCertificar> eventos) {
        this.subscription = subscription;
        this.documents = documents;
        this.sales = sales;
        this.tenant = tenant;
        this.settings = settings;
        this.bandeja = bandeja;
        this.emision = emision;
        this.eventos = eventos;
    }

    /** Cómo certifica la empresa: simulado, pruebas o produccion. Lo muestra la barra superior de maya-ui. */
    public String modo() {
        return settings.modo(tenant.getCompanyId());
    }

    @Transactional
    public Page<FelDtos.Response> list(Pageable pageable) {
        return documents.findByCompanyIdOrderByIdDesc(tenant.getCompanyId(), pageable)
                .map(FelService::toResponse);
    }

    @Transactional
    public FelDtos.Response get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public FelDtos.Response certify(FelDtos.CertifyRequest req) {
        Long companyId = tenant.getCompanyId();
        // Límite de documentos FEL del mes del plan (409 LIMIT_REACHED).
        subscription.checkFel(companyId);
        sales.lockFor(companyId, req.saleId());
        Sale sale = sales.findByIdAndCompanyId(req.saleId(), companyId)
                .orElseThrow(() -> new ResourceNotFoundException("Venta " + req.saleId() + " no encontrada"));
        if ("cancelled".equalsIgnoreCase(sale.getStatus())) {
            throw new IllegalStateException("La venta " + sale.visibleNumber() + " está anulada; no se certifica.");
        }
        // Un mismo documento certificado dos veces son dos facturas ante la SAT.
        for (FelDocument d : documents.findBySaleIdAndCompanyIdOrderByIdDesc(sale.getId(), companyId)) {
            if (FelStatus.AUTORIZADO.equalsIgnoreCase(d.getStatus())) {
                throw new IllegalStateException("La venta " + sale.visibleNumber() + " ya tiene un DTE certificado.");
            }
            if (FelStatus.PENDIENTE.equals(d.getStatus()) || FelStatus.RECHAZADO.equals(d.getStatus())) {
                throw new IllegalStateException("La venta " + sale.visibleNumber() + " ya tiene un DTE por certificar: reenvía ese.");
            }
        }

        FelDocument dte = new FelDocument();
        dte.setCompanyId(companyId);
        dte.setSale(sale);
        dte.setDteType(req.dteType() != null ? req.dteType() : "FACT");
        dte.setReceptorName(sale.getClient() != null ? sale.getClient().getName() : "Consumidor Final");
        dte.setReceptorNit(sale.getClient() != null && sale.getClient().getNit() != null
                ? sale.getClient().getNit() : "CF");
        dte.setTaxableAmount(sale.getSubtotal() != null ? sale.getSubtotal() : BigDecimal.ZERO);
        dte.setExemptAmount(BigDecimal.ZERO);
        dte.setTax(sale.getTax() != null ? sale.getTax() : BigDecimal.ZERO);
        dte.setTotal(sale.getTotal() != null ? sale.getTotal() : BigDecimal.ZERO);
        dte.setMode(modoPara(sale));
        if (FelSettingsService.SIMULADO.equals(dte.getMode())) {
            simular(dte, req.series());
            return toResponse(documents.save(dte));
        }
        porCertificar(dte, sale);
        FelDocument guardado = documents.save(dte);
        eventos.publishEvent(new FelJobs.PorCertificar(guardado.getId()));
        return toResponse(guardado);
    }

    private static void simular(FelDocument dte, @Nullable String serie) {
        dte.setSeries(serie != null ? serie : "A");
        dte.setNumber(String.valueOf(Instant.now().toEpochMilli() % 1_000_000));
        dte.setUuid(UUID.randomUUID().toString());
        dte.setAuthorizationNumber(UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase());
        dte.setStatus(FelStatus.AUTORIZADO);
        dte.setIssuedAt(Instant.now());
        dte.setCertifiedAt(Instant.now());
    }

    /**
     * Revisa lo que la SAT rechazaría y ya se sabe aquí: mejor no registrar la venta, con el cliente
     * enfrente, que registrarla con una factura que no va a salir.
     */
    private void porCertificar(FelDocument dte, Sale sale) {
        if (!CERTIFICABLES.contains(dte.getDteType())) {
            throw new IllegalStateException("La factura electrónica todavía no emite documentos " + dte.getDteType()
                    + ". Usa factura, nota de crédito o nota de débito.");
        }
        if (sale.getTaxRate() == null || sale.getTaxRate().compareTo(DteRules.IVA) != 0) {
            throw new IllegalStateException("La factura electrónica solo se emite con IVA del 12 %, y esta venta lleva "
                    + (sale.getTaxRate() == null ? "0" : sale.getTaxRate().stripTrailingZeros().toPlainString()) + " %.");
        }
        Dte.Receptor receptor = DteRules.receptor(dte.getReceptorNit(), dte.getReceptorName());
        revisarTope(sale.getTotal(), receptor);
        dte.setReceptorNit(receptor.id());
        dte.setReceptorName(receptor.nombre());
        dte.setStatus(FelStatus.PENDIENTE);
        dte.setReference(FelOutbox.nuevaReferencia());
        dte.setIssuedAt(sale.getSaleDate());
        dte.setNextAttemptAt(Instant.now().plus(GRACIA));
    }

    private void revisarTope(BigDecimal total, Dte.Receptor receptor) {
        BigDecimal tope = settings.topeConsumidorFinal(tenant.getCompanyId());
        if (tope != null && NitGuatemala.esConsumidorFinal(receptor.id()) && total.compareTo(tope) >= 0) {
            throw new IllegalStateException("Desde Q " + tope.toPlainString() + " la factura lleva el NIT o el DPI del cliente: elige uno.");
        }
    }

    /** Una nota sigue a la factura que modifica: la de una venta simulada también es simulada. */
    private String modoPara(Sale sale) {
        if (sale.getRelatedSaleId() == null) return modo();
        return modoDeNota(sale.getRelatedSaleId(), sale.getDocType());
    }

    /**
     * Cómo se certificaría una nota sobre una venta.
     *
     * @throws IllegalStateException si hoy no se puede emitir, y por qué
     */
    @Transactional
    public String modoDeNota(Long ventaId, String tipo) {
        String actual = modo();
        FelDocument origen = documents.findBySaleIdAndCompanyIdOrderByIdDesc(ventaId, tenant.getCompanyId()).stream()
                .filter(d -> !FelStatus.ANULADO.equals(d.getStatus()) && !FelStatus.DESCARTADO.equals(d.getStatus()))
                .findFirst().orElse(null);
        boolean simulada = FelSettingsService.SIMULADO.equals(actual);
        if (origen == null) {
            if (simulada) return actual;
            throw new IllegalStateException("La factura de esa venta no está certificada: certifícala en Facturación antes de modificarla.");
        }
        if (FelSettingsService.SIMULADO.equals(origen.getMode())) return FelSettingsService.SIMULADO;
        if (!origen.getMode().equals(actual)) {
            if (FelSettingsService.PRODUCCION.equals(origen.getMode())) {
                throw new IllegalStateException("La factura de esa venta está en la SAT y la certificación de la empresa está desactivada. Avisa a Stackline.");
            }
            return FelSettingsService.SIMULADO;   // Una de pruebas no tiene nada que modificar en la SAT.
        }
        if (!FelStatus.AUTORIZADO.equals(origen.getStatus())) {
            throw new IllegalStateException("La factura de esa venta todavía no está certificada. Espera a que salga, o corrígela en Facturación.");
        }
        if (NitGuatemala.esConsumidorFinal(origen.getReceptorNit())) {
            throw new IllegalStateException("NDEB".equals(tipo)
                    ? "La SAT no acepta notas de débito a consumidor final. Cobra la diferencia con otra factura."
                    : "La SAT no acepta notas de crédito a consumidor final. Anula la venta y vuelve a facturar lo que se queda el cliente.");
        }
        return actual;
    }

    // ── Reenviar ─────────────────────────────────────────────────────────

    /**
     * Lo envía ya, corregido si lo rechazaron, y dice cómo quedó. Sin @Transactional: espera al
     * certificador, y cada paso guarda lo suyo.
     */
    public FelDtos.Response reenviar(Long id, @Nullable FelDtos.RetryRequest req) {
        FelOutbox.Estado d = propio(id);
        Dte.Receptor receptor = null;
        if (req != null && req.receptorNit() != null && !req.receptorNit().isBlank()) {
            receptor = DteRules.receptor(req.receptorNit(), req.receptorName());
            revisarTope(bandeja.total(d.id()), receptor);
        }
        bandeja.reabrir(d.id(), receptor);
        emision.enviarYEsperar(d.id());
        return bandeja.leer(d.id());
    }

    /** Reenvía el DTE por certificar de una venta o de una nota. false si no tiene ninguno. */
    public boolean reenviarDeVenta(Long saleId) {
        FelOutbox.Estado d = bandeja.deVenta(tenant.getCompanyId(), saleId).stream()
                .filter(x -> FelStatus.PENDIENTE.equals(x.status()) || FelStatus.RECHAZADO.equals(x.status()))
                .findFirst().orElse(null);
        if (d == null) return false;
        reenviar(d.id(), null);
        return true;
    }

    /** Espera a que salga un DTE recién guardado y dice cómo quedó. */
    public FelDtos.Response esperar(FelDtos.Response dte) {
        if (!FelStatus.PENDIENTE.equals(dte.status())) return dte;
        emision.enviarYEsperar(dte.id());
        return bandeja.leer(dte.id());
    }

    public byte[] pdf(Long id) {
        return emision.pdf(certificado(id));
    }

    /** El documento legal, tal como lo firmó el certificador. */
    public String xml(Long id) {
        return bandeja.xml(certificado(id).id());
    }

    /** El documento con que se anuló, también firmado: el de la factura no dice que se anuló. */
    public String xmlDeAnulacion(Long id) {
        return bandeja.xmlDeAnulacion(certificado(id).id())
                .orElseThrow(() -> new ResourceNotFoundException("El DTE " + id + " no tiene guardado su documento de anulación"));
    }

    private FelOutbox.Estado certificado(Long id) {
        FelOutbox.Estado d = propio(id);
        if (FelSettingsService.SIMULADO.equals(d.modo())) {
            throw new IllegalStateException("Ese DTE es una simulación: la SAT no tiene un documento que descargar.");
        }
        if (d.autorizacion() == null) throw new IllegalStateException("Ese DTE todavía no está certificado.");
        return d;
    }

    private FelOutbox.Estado propio(Long id) {
        Long companyId = tenant.getCompanyId();
        return bandeja.buscar(id).filter(d -> d.companyId().equals(companyId))
                .orElseThrow(() -> new ResourceNotFoundException("DTE " + id + " no encontrado"));
    }

    // ── Anular ───────────────────────────────────────────────────────────

    /**
     * Antes de deshacer nada de una venta: si no se sabe si su DTE se certificó, se averigua. Va al
     * principio porque escribe en su propia transacción, y la de la anulación todavía no retiene nada.
     */
    public void prepararAnulacion(Sale sale) {
        for (FelOutbox.Estado d : bandeja.deVenta(tenant.getCompanyId(), sale.getId())) {
            if (FelStatus.PENDIENTE.equals(d.status()) && (d.sinRespuesta() || d.enviando())) {
                FelOutbox.Estado s = emision.enviarYEsperar(d.id());
                if (FelStatus.PENDIENTE.equals(s.status()) && s.sinRespuesta()) {
                    throw new IllegalStateException("La factura se envió y el certificador no ha contestado si quedó certificada. "
                            + "Intenta anular de nuevo en unos minutos.");
                }
            }
        }
    }

    /**
     * Anula los DTE vigentes de una venta. Lo último de la anulación: si el certificador no la acepta,
     * esto lanza y todo lo demás se deshace.
     */
    @Transactional
    public void anularDeVenta(Sale sale, String motivo) {
        String actual = modo();
        for (FelOutbox.Estado d : bandeja.deVenta(tenant.getCompanyId(), sale.getId())) {
            switch (d.status()) {
                case FelStatus.AUTORIZADO -> anular(d, actual, motivo);
                case FelStatus.PENDIENTE, FelStatus.RECHAZADO -> {
                    if (documents.discard(d.id(), Instant.now(), motivo) == 0) {
                        throw new IllegalStateException("La factura se está certificando en este momento. Intenta anular de nuevo en unos segundos.");
                    }
                }
                default -> { }
            }
        }
    }

    private void anular(FelOutbox.Estado d, String actual, String motivo) {
        if (d.modo().equals(actual) && !FelSettingsService.SIMULADO.equals(actual)) {
            emision.anular(d, DteRules.recortar(motivo, MAXIMO_MOTIVO));
        } else if (FelSettingsService.PRODUCCION.equals(d.modo())) {
            throw new IllegalStateException("La factura está en la SAT y la certificación de la empresa está desactivada: no se puede anular. Avisa a Stackline.");
        } else {
            documents.markAnnulled(d.id(), Instant.now(), motivo, null);
        }
    }

    private FelDocument find(Long id) {
        return documents.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("DTE " + id + " no encontrado"));
    }

    static FelDtos.Response toResponse(FelDocument d) {
        return new FelDtos.Response(d.getId(),
                d.getSale() != null ? d.getSale().getId() : null,
                d.getDteType(), d.getSeries(), d.getNumber(), d.getUuid(), d.getAuthorizationNumber(),
                d.getReceptorName(), d.getReceptorNit(), d.getTaxableAmount(), d.getExemptAmount(),
                d.getTax(), d.getTotal(), d.getStatus(), d.getIssuedAt(), d.getCertifiedAt(),
                d.getAnnulledAt(), d.getAnnulReason(), d.getAnnulmentXml() != null, d.getMode(), d.getLastError(), d.getAttempts());
    }
}
