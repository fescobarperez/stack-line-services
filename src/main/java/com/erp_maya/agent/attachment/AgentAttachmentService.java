package com.erp_maya.agent.attachment;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Optional;

/**
 * Archivos del chat del asistente: imágenes (JPEG, PNG o WebP) y PDF. Se
 * validan por su contenido, no por el tipo que declare el navegador, y pesan
 * a lo sumo {@link #MAX_BYTES}: es el mismo tope con que el asistente los lee.
 */
@Singleton
public class AgentAttachmentService {

    public static final int MAX_BYTES = 5 * 1024 * 1024;
    public static final String PDF = "application/pdf";
    /** Días que vive un adjunto que no se usó en ninguna compra. */
    public static final String KEY_RETENTION = "assistant.attachments.retention_days";
    private static final long DEFAULT_RETENTION_DAYS = 7;

    private final AgentAttachmentRepository repository;
    private final CompanySettingRepository settings;
    private final TenantContext tenant;

    public AgentAttachmentService(AgentAttachmentRepository repository, CompanySettingRepository settings,
                                  TenantContext tenant) {
        this.repository = repository;
        this.settings = settings;
        this.tenant = tenant;
    }

    @Transactional
    public AgentAttachmentDtos.Saved save(AgentAttachmentDtos.Upload req, Long userId) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(req.contentBase64().trim());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("El archivo no llegó bien codificado; vuelva a adjuntarlo.");
        }
        if (bytes.length == 0) {
            throw new IllegalStateException("El archivo está vacío.");
        }
        if (bytes.length > MAX_BYTES) {
            throw new IllegalStateException("El archivo pesa más de " + (MAX_BYTES / 1_048_576) + " MB.");
        }
        String mime = formato(bytes);
        if (mime == null) {
            throw new IllegalStateException("Solo se pueden adjuntar imágenes JPG, PNG o WebP, o un PDF.");
        }
        Long companyId = tenant.getCompanyId();
        AgentAttachment a = new AgentAttachment();
        a.setCompanyId(companyId);
        a.setUserId(userId);
        a.setMimeType(mime);
        a.setFileName(req.fileName() == null || req.fileName().isBlank() ? null : req.fileName().trim());
        a.setSizeBytes(bytes.length);
        a.setContent(bytes);
        Instant ahora = Instant.now();
        a.setCreatedAt(ahora);
        a.setExpiresAt(ahora.plus(retencion(companyId), ChronoUnit.DAYS));
        AgentAttachment saved = repository.save(a);
        return new AgentAttachmentDtos.Saved(saved.getId(), mime, bytes.length);
    }

    /**
     * El archivo tal como se adjuntó en el chat: solo para quien lo subió (el
     * asistente la pide con el token de ese usuario). Ya registrada, se ve
     * desde la factura de compra con el permiso de compras.
     */
    @Transactional
    public Optional<AgentAttachment> get(Long id, Long userId) {
        return repository.findByIdAndCompanyId(id, tenant.getCompanyId())
                .filter(a -> userId != null && userId.equals(a.getUserId()))
                .filter(a -> a.getExpiresAt() == null || a.getExpiresAt().isAfter(Instant.now()));
    }

    /** El respaldo de una factura de compra, si se registró con una imagen. */
    @Transactional
    public Optional<AgentAttachment> forPurchaseInvoice(Long invoiceId) {
        return repository.findFirstByCompanyIdAndPurchaseInvoiceId(tenant.getCompanyId(), invoiceId);
    }

    /** Liga el adjunto a la factura: deja de vencer porque ahora es su respaldo. */
    @Transactional
    public void linkToPurchaseInvoice(Long attachmentId, Long invoiceId) {
        AgentAttachment a = repository.findByIdAndCompanyId(attachmentId, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Adjunto " + attachmentId + " no encontrado"));
        a.setPurchaseInvoiceId(invoiceId);
        a.setExpiresAt(null);
        repository.update(a);
    }

    @Transactional
    public int deleteExpired() {
        return repository.deleteExpired(Instant.now());
    }

    private long retencion(Long companyId) {
        return settings.findByCompanyIdAndSettingKey(companyId, KEY_RETENTION)
                .map(s -> {
                    try {
                        long d = Long.parseLong(s.getSettingValue().trim());
                        return d >= 1 && d <= 365 ? d : DEFAULT_RETENTION_DAYS;
                    } catch (RuntimeException e) {
                        return DEFAULT_RETENTION_DAYS;
                    }
                })
                .orElse(DEFAULT_RETENTION_DAYS);
    }

    /** Tipo por los primeros bytes del archivo, o null si no es un formato admitido. */
    static String formato(byte[] b) {
        if (b.length >= 3 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8 && (b[2] & 0xFF) == 0xFF) {
            return "image/jpeg";
        }
        if (b.length >= 8 && (b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') {
            return "image/png";
        }
        if (b.length >= 12 && b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
                && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P') {
            return "image/webp";
        }
        if (esPdf(b)) {
            return PDF;
        }
        return null;
    }

    /** «%PDF-» al inicio; la norma lo admite dentro del primer KB (hay generadores que anteponen basura). */
    static boolean esPdf(byte[] b) {
        int limite = Math.min(b.length - 4, 1024);
        for (int i = 0; i < limite; i++) {
            if (b[i] == '%' && b[i + 1] == 'P' && b[i + 2] == 'D' && b[i + 3] == 'F' && b[i + 4] == '-') {
                return true;
            }
        }
        return false;
    }
}
