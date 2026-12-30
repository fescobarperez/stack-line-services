package com.erp_maya.fel.service;

import com.erp_maya.fel.digifact.DigifactClient;
import com.erp_maya.fel.domain.FelDocument;
import com.erp_maya.fel.dto.FelDtos;
import com.erp_maya.fel.repository.FelDocumentRepository;
import com.erp_maya.pos.domain.Sale;
import com.erp_maya.pos.domain.SaleItem;
import com.erp_maya.pos.repository.SaleRepository;
import com.erp_maya.returns.repository.CreditNoteRepository;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.data.model.Pageable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;
import jakarta.transaction.Transactional.TxType;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Los DTE que van hacia el certificador. Cada paso en su propia transacción, corta: entre tomar un
 * documento y guardar qué pasó con él está la llamada, que no debe retener una conexión, y lo que el
 * certificador ya hizo tiene que quedar escrito aunque falle lo demás.
 *
 * No usa TenantContext: también corre sin petición, desde {@link FelJobs}.
 */
@Singleton
public class FelOutbox {

    /** Más de lo que tarda la llamada más larga: pasado esto, quien lo tomó ya no está. */
    private static final Duration RESERVA = Duration.ofMinutes(2);
    /** Cuánto esperar después de cada intento fallido; del último en adelante, siempre igual. */
    private static final List<Duration> ESPERAS = List.of(Duration.ofSeconds(30), Duration.ofMinutes(1),
            Duration.ofMinutes(2), Duration.ofMinutes(5), Duration.ofMinutes(10), Duration.ofMinutes(15));
    /** La SAT no acepta una fecha de emisión de hace más de cinco días. */
    private static final int DIAS_PARA_EMITIR = 5;
    private static final int MAXIMO_MOTIVO = 50;
    /** Lo que cabe en la nota de crédito (credit_notes.fel_error). */
    private static final int MAXIMO_ERROR = 400;

    /**
     * Un documento tomado para enviarlo.
     *
     * @param sinRespuestaAntes ya se había enviado sin saber qué pasó
     */
    public record Envio(Long id, Long companyId, String modo, Dte dte, boolean sinRespuestaAntes) {}

    /** Lo que hace falta saber de un DTE para decidir qué hacer con él, leído en el momento. */
    public record Estado(Long id, Long companyId, String modo, String status, boolean sinRespuesta, boolean enviando,
                         @Nullable String autorizacion, @Nullable String receptor, @Nullable Instant emitido, @Nullable String error) {}

    private final FelDocumentRepository documents;
    private final SaleRepository sales;
    private final CreditNoteRepository notes;
    private final FelSettingsService settings;

    public FelOutbox(FelDocumentRepository documents, SaleRepository sales, CreditNoteRepository notes, FelSettingsService settings) {
        this.documents = documents;
        this.sales = sales;
        this.notes = notes;
        this.settings = settings;
    }

    /** Los que ya toca enviar, el que más ha esperado primero. */
    @Transactional(TxType.REQUIRES_NEW)
    public List<Estado> porEnviar(int cuantos) {
        return documents.findDue(Instant.now(), Pageable.from(0, cuantos)).stream().map(FelOutbox::estado).toList();
    }

    @Transactional(TxType.REQUIRES_NEW)
    public Estado estado(Long id) {
        return estado(documents.findById(id).orElseThrow());
    }

    @Transactional(TxType.REQUIRES_NEW)
    public Optional<Estado> buscar(Long id) {
        return documents.findById(id).map(FelOutbox::estado);
    }

    @Transactional(TxType.REQUIRES_NEW)
    public FelDtos.Response leer(Long id) {
        return FelService.toResponse(documents.findById(id).orElseThrow());
    }

    @Transactional(TxType.REQUIRES_NEW)
    public BigDecimal total(Long id) {
        return documents.findById(id).orElseThrow().getTotal();
    }

    @Transactional(TxType.REQUIRES_NEW)
    public String xml(Long id) {
        return documents.findById(id).orElseThrow().getXml();
    }

    @Transactional(TxType.REQUIRES_NEW)
    public Optional<String> xmlDeAnulacion(Long id) {
        return documents.findById(id).map(FelDocument::getAnnulmentXml);
    }

    /** Los DTE de una venta, el más reciente primero. */
    @Transactional(TxType.REQUIRES_NEW)
    public List<Estado> deVenta(Long companyId, Long saleId) {
        return documents.findBySaleIdAndCompanyIdOrderByIdDesc(saleId, companyId).stream().map(FelOutbox::estado).toList();
    }

    /** Lo reserva y lo arma. Vacío si no hay nada que enviar, o si alguien más lo está enviando. */
    @Transactional(TxType.REQUIRES_NEW)
    public Optional<Envio> tomar(Long id) {
        Instant ahora = Instant.now();
        // Un solo UPDATE: de dos que lleguen a la vez, uno se queda sin nada que hacer.
        if (documents.claim(id, ahora, ahora.plus(RESERVA)) == 0) return Optional.empty();
        FelDocument d = documents.findById(id).orElseThrow();
        boolean antes = d.isUnanswered();
        try {
            if (!d.getMode().equals(settings.modo(d.getCompanyId()))) {
                throw new IllegalStateException("La empresa ya no certifica en " + d.getMode() + ".");
            }
            Dte dte = armar(d);
            d.setIssuerNit(dte.emisor().nit());
            d.setIssuerName(dte.emisor().nombre());
            d.setPhrases(DteRules.textoDe(dte.emisor().frases()));
            d.setUnanswered(true);
            documents.update(d);
            return Optional.of(new Envio(id, d.getCompanyId(), d.getMode(), dte, antes));
        } catch (IllegalStateException e) {
            esperar(d, e.getMessage(), antes);
            return Optional.empty();
        }
    }

    @Transactional(TxType.REQUIRES_NEW)
    public void certificado(Long id, DigifactClient.Certificado c) {
        FelDocument d = documents.findById(id).orElseThrow();
        if (!FelStatus.PENDIENTE.equals(d.getStatus())) return;
        d.setStatus(FelStatus.AUTORIZADO);
        d.setUuid(c.autorizacion());
        d.setAuthorizationNumber(c.autorizacion());
        d.setSeries(c.serie());
        d.setNumber(c.numero());
        d.setIssuedAt(c.emitido());
        d.setCertifiedAt(c.certificado());
        d.setReceptorNit(c.receptorId());
        d.setReceptorName(c.receptorNombre());
        d.setCertifierNit(c.certificadorNit());
        d.setCertifierName(c.certificadorNombre());
        d.setXml(c.xml());
        d.setLastError(null);
        soltar(d);
        documents.update(d);
        sales.certificada(d.getSale().getId(), c.serie() + "-" + c.numero());
        enLaNota(d, "autorizada");
    }

    /** No lo aceptaron: ya no se reintenta solo. */
    @Transactional(TxType.REQUIRES_NEW)
    public void rechazado(Long id, String motivo) {
        FelDocument d = documents.findById(id).orElseThrow();
        if (!FelStatus.PENDIENTE.equals(d.getStatus())) return;
        d.setStatus(FelStatus.RECHAZADO);
        d.setLastError(DteRules.recortar(motivo, MAXIMO_ERROR));
        soltar(d);
        documents.update(d);
        enLaNota(d, "rechazada");
    }

    /** @param sinRespuesta si pudo haberse certificado */
    @Transactional(TxType.REQUIRES_NEW)
    public void reintentar(Long id, String motivo, boolean sinRespuesta) {
        FelDocument d = documents.findById(id).orElseThrow();
        if (FelStatus.PENDIENTE.equals(d.getStatus())) esperar(d, motivo, sinRespuesta);
    }

    /**
     * Vuelve a dejarlo por enviar, con otro receptor si se pide.
     *
     * Un rechazado lleva referencia nueva: con la anterior, el certificador contestaría lo mismo. Uno del que
     * no se sabe si salió conserva la suya y su receptor, porque puede ya estar certificado.
     */
    @Transactional(TxType.REQUIRES_NEW)
    public void reabrir(Long id, @Nullable Dte.Receptor receptor) {
        FelDocument d = documents.findById(id).orElseThrow();
        boolean rechazado = FelStatus.RECHAZADO.equals(d.getStatus());
        if (!rechazado && !FelStatus.PENDIENTE.equals(d.getStatus())) {
            throw new IllegalStateException("Este DTE ya no está por certificar.");
        }
        if (receptor != null && !receptor.id().equals(d.getReceptorNit())) {
            if (d.isUnanswered()) {
                throw new IllegalStateException("Todavía no se sabe si esta factura se certificó. Envíala de nuevo antes de cambiar a quién va.");
            }
            if (d.getSale().getRelatedSaleId() != null) {
                throw new IllegalStateException("Una nota va a nombre del mismo cliente que su factura; no se puede cambiar.");
            }
        }
        if (receptor != null && !d.isUnanswered()) {
            d.setReceptorNit(receptor.id());
            d.setReceptorName(receptor.nombre());
        }
        if (rechazado) {
            d.setStatus(FelStatus.PENDIENTE);
            d.setReference(nuevaReferencia());
            d.setAttempts(0);
            enLaNota(d, "pendiente");
        }
        d.setNextAttemptAt(Instant.now());
        documents.update(d);
    }

    @Transactional(TxType.REQUIRES_NEW)
    public void anulado(Long id, String motivo, @Nullable String xml) {
        documents.markAnnulled(id, Instant.now(), motivo, xml);
    }

    private void esperar(FelDocument d, String motivo, boolean sinRespuesta) {
        soltar(d);
        d.setLastError(DteRules.recortar(motivo, MAXIMO_ERROR));
        d.setUnanswered(sinRespuesta);
        d.setNextAttemptAt(Instant.now().plus(ESPERAS.get(Math.min(Math.max(d.getAttempts(), 1), ESPERAS.size()) - 1)));
        documents.update(d);
        enLaNota(d, "pendiente");
    }

    private static void soltar(FelDocument d) {
        d.setSendingUntil(null);
        d.setNextAttemptAt(null);
        d.setUnanswered(false);
    }

    /** Devoluciones guarda aparte cómo va el DTE de cada nota de crédito. */
    private void enLaNota(FelDocument d, String estado) {
        if (!"NCRE".equals(d.getDteType())) return;
        notes.updateFel(d.getCompanyId(), d.getSale().getId(), estado, d.getUuid(), d.getLastError());
    }

    private Dte armar(FelDocument d) {
        Sale s = d.getSale();
        List<DteRules.Linea> lineas = s.getItems().stream().sorted(Comparator.comparing(SaleItem::getId))
                .map(i -> new DteRules.Linea(esServicio(i), i.description(),
                        i.getQuantity(), i.unitLabel(), i.getUnitPrice(), i.getDiscount(), i.getLineTotal()))
                .toList();
        Instant limite = Instant.now().minus(DIAS_PARA_EMITIR, ChronoUnit.DAYS).plus(1, ChronoUnit.HOURS);
        Instant emitido = s.getSaleDate() == null || s.getSaleDate().isBefore(limite) ? Instant.now() : s.getSaleDate();
        return new Dte(d.getDteType(), emitido, d.getReference(), settings.emisor(d.getCompanyId(), s.getBranch()),
                DteRules.receptor(d.getReceptorNit(), d.getReceptorName()),
                DteRules.renglones(lineas, s.getTotal()), s.getRelatedSaleId() == null ? null : origen(d, s));
    }

    /** Lo que no sale de bodega: un renglón sin producto, o uno que no lleva existencia. */
    private static boolean esServicio(SaleItem i) {
        return i.getProduct() == null || Boolean.FALSE.equals(i.getProduct().getTracksStock());
    }

    private Dte.Origen origen(FelDocument d, Sale s) {
        FelDocument o = documents.findBySaleIdAndCompanyIdOrderByIdDesc(s.getRelatedSaleId(), d.getCompanyId()).stream()
                .filter(x -> FelStatus.AUTORIZADO.equals(x.getStatus())).findFirst()
                .orElseThrow(() -> new IllegalStateException("El documento que modifica no está certificado."));
        LocalDate dia = o.getIssuedAt().atZone(DteRules.GUATEMALA).toLocalDate();
        return new Dte.Origen(o.getUuid(), dia, o.getSeries(), o.getNumber(),
                DteRules.recortar(s.getReason() == null || s.getReason().isBlank() ? "Ajuste" : s.getReason(), MAXIMO_MOTIVO));
    }

    private static Estado estado(FelDocument d) {
        boolean enviando = d.getSendingUntil() != null && d.getSendingUntil().isAfter(Instant.now());
        return new Estado(d.getId(), d.getCompanyId(), d.getMode(), d.getStatus(), d.isUnanswered(), enviando,
                d.getUuid(), d.getReceptorNit(), d.getIssuedAt(), d.getLastError());
    }

    static String nuevaReferencia() {
        return UUID.randomUUID().toString().toUpperCase();
    }
}
