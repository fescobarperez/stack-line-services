package com.erp_maya.salud.service;

import com.erp_maya.common.ResourceNotFoundException;
import com.erp_maya.common.TenantContext;
import com.erp_maya.salud.domain.FollowUp;
import com.erp_maya.salud.domain.FollowUpAnswer;
import com.erp_maya.salud.domain.FollowUpRow;
import com.erp_maya.salud.dto.CajaDtos;
import com.erp_maya.salud.dto.ClinicalDtos;
import com.erp_maya.salud.repository.FollowUpAnswerRepository;
import com.erp_maya.salud.repository.FollowUpRepository;
import com.erp_maya.salud.repository.FollowUpRowRepository;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static com.erp_maya.salud.service.SaludAccess.AGENDA;
import static com.erp_maya.salud.service.SaludAccess.CLINICAL;
import static com.erp_maya.salud.service.SaludAccess.EDITAR;
import static com.erp_maya.salud.service.SaludAccess.FOLLOWUP;
import static com.erp_maya.salud.service.SaludAccess.VER;

/**
 * Seguimiento de controles: la bandeja de recepción (vencidos y por vencer,
 * para llamar o agendar) y la respuesta del paciente al recordatorio.
 *
 * Recepción ve quién, con quién y para cuándo; el caso, las notas y cómo
 * dice sentirse el paciente son datos clínicos y solo los ve quien tiene
 * clinical_record. Sí ve que el paciente contestó, para no llamarle dos veces.
 */
@Singleton
public class FollowUpService {

    static final int MAX_DIAS = 90;
    private static final int LIMITE = 300;
    /** Por dónde llegó la respuesta. */
    static final String TINO = "tino";
    static final String RECEPCION = "recepcion";

    private final FollowUpRowRepository rows;
    private final FollowUpRepository followUps;
    private final FollowUpAnswerRepository answers;
    private final TenantContext tenant;

    public FollowUpService(FollowUpRowRepository rows, FollowUpRepository followUps, FollowUpAnswerRepository answers,
                           TenantContext tenant) {
        this.rows = rows;
        this.followUps = followUps;
        this.answers = answers;
        this.tenant = tenant;
    }

    /** Controles pendientes (sin cita) que vencen en los próximos `days` días o ya vencieron. */
    @Transactional
    public List<CajaDtos.FollowUpItem> inbox(SaludAccess.Actor actor, @Nullable Integer days, @Nullable Long professionalId) {
        actor.require(FOLLOWUP, VER);
        int d = days == null ? 30 : Math.max(0, Math.min(MAX_DIAS, days));
        LocalDate hoy = PatientRules.today();
        boolean clinico = actor.can(CLINICAL, VER) && !actor.service();
        return items(rows.pending(tenant.getCompanyId(), hoy.plusDays(d), professionalId == null ? 0L : professionalId, LIMITE),
                hoy, clinico);
    }

    /** Los vencidos, para el reporte. */
    @Transactional
    public List<CajaDtos.FollowUpItem> overdue(SaludAccess.Actor actor, int limite) {
        LocalDate hoy = PatientRules.today();
        boolean clinico = actor.can(CLINICAL, VER) && !actor.service();
        return items(rows.pending(tenant.getCompanyId(), hoy.minusDays(1), 0L, limite), hoy, clinico);
    }

    private List<CajaDtos.FollowUpItem> items(List<FollowUpRow> controles, LocalDate hoy, boolean clinico) {
        Map<Long, List<FollowUpAnswer>> dichas = byFollowUp(answers, controles.stream().map(FollowUpRow::getId).toList());
        return controles.stream().map(r -> item(r, dichas.getOrDefault(r.getId(), List.of()), hoy, clinico)).toList();
    }

    /** Las respuestas de cada control, de la primera a la última. */
    static Map<Long, List<FollowUpAnswer>> byFollowUp(FollowUpAnswerRepository answers, List<Long> ids) {
        return ids.isEmpty() ? Map.of()
                : answers.findByFollowUpIdInOrderById(ids).stream().collect(Collectors.groupingBy(FollowUpAnswer::getFollowUpId));
    }

    /**
     * Lo que contestó el paciente. Lo manda el asistente (botones del
     * recordatorio) o recepción si el paciente lo dijo por teléfono. El
     * asistente debe mandar el teléfono del chat: tiene que ser el del paciente.
     * Se agrega a lo que ya había contado: ninguna respuesta borra otra.
     */
    @Transactional
    public CajaDtos.FeedbackResult feedback(SaludAccess.Actor actor, Long id, CajaDtos.FeedbackRequest req) {
        actor.require(AGENDA, EDITAR);
        FollowUpRow r = rows.findByIdAndCompanyId(id, tenant.getCompanyId())
                .orElseThrow(() -> new ResourceNotFoundException("Control " + id + " no encontrado"));
        if (actor.service() && !mismoTelefono(r.getPatientPhone(), req.phone())) {
            throw new SaludForbiddenException("Ese control no es de este número.");
        }
        if (!ClinicalRules.FU_PENDIENTE.equals(r.getStatus()) && !ClinicalRules.FU_AGENDADO.equals(r.getStatus())) {
            throw new IllegalStateException("Ese control ya está «" + r.getStatus() + "».");
        }
        String feeling = CajaRules.feeling(req.feeling());
        FollowUp f = followUps.findById(id).orElseThrow();
        String nota = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (nota != null && nota.length() > 500) nota = nota.substring(0, 500);
        Instant ahora = Instant.now();
        f.setFeeling(feeling);
        f.setFeelingAt(ahora);
        f.setFeelingNote(nota);
        followUps.update(f);
        FollowUpAnswer a = new FollowUpAnswer();
        a.setCompanyId(f.getCompanyId());
        a.setFollowUpId(f.getId());
        a.setSource(actor.service() ? TINO : RECEPCION);
        a.setFeeling(feeling);
        a.setNote(nota);
        a.setCreatedBy(actor.service() ? null : actor.userId());
        a.setCreatedAt(ahora);
        answers.save(a);
        return new CajaDtos.FeedbackResult(f.getId(), f.getPatientId(), r.getPatientName(), r.getProfessionalId(), r.getProfessionalName(),
                r.getTypeId(), r.getTypeName(), r.getDueOn(), f.getStatus(), feeling);
    }

    static List<ClinicalDtos.FollowUpAnswerView> views(List<FollowUpAnswer> dichas) {
        return dichas.stream().map(a -> new ClinicalDtos.FollowUpAnswerView(a.getSource(), a.getFeeling(), a.getNote(), a.getCreatedAt())).toList();
    }

    static CajaDtos.FollowUpItem item(FollowUpRow r, List<FollowUpAnswer> dichas, LocalDate hoy, boolean clinico) {
        return new CajaDtos.FollowUpItem(r.getId(), r.getPatientId(), r.getPatientName(), r.getPatientPhone(),
                r.getRecordNumber(), r.getProfessionalId(), r.getProfessionalName(), r.getTypeId(), r.getTypeName(),
                r.getDueOn(), ChronoUnit.DAYS.between(hoy, r.getDueOn()), r.getReminderStatus(), r.getReminderSentAt(),
                r.getFeeling() != null,
                dichas.stream().anyMatch(a -> TINO.equals(a.getSource())),
                r.getCaseId(),
                clinico ? r.getCaseTitle() : null,
                clinico ? r.getNotes() : null,
                clinico ? r.getFeeling() : null,
                clinico ? r.getFeelingAt() : null,
                clinico ? r.getFeelingNote() : null,
                clinico ? views(dichas) : null);
    }

    /** Mismo número si coinciden los últimos 8 dígitos (con o sin 502, guiones o espacios). */
    static boolean mismoTelefono(@Nullable String a, @Nullable String b) {
        String x = a == null ? "" : a.replaceAll("\\D", "");
        String y = b == null ? "" : b.replaceAll("\\D", "");
        return x.length() >= 8 && y.length() >= 8 && x.substring(x.length() - 8).equals(y.substring(y.length() - 8));
    }
}
