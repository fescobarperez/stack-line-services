package com.erp_maya.salud.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.salud.domain.FollowUp;
import com.erp_maya.salud.domain.FollowUpAnswer;
import com.erp_maya.salud.domain.FollowUpRow;
import com.erp_maya.salud.dto.CajaDtos;
import com.erp_maya.salud.repository.FollowUpAnswerRepository;
import com.erp_maya.salud.repository.FollowUpRepository;
import com.erp_maya.salud.repository.FollowUpRowRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lo que cuenta el paciente se agrega: anotar otra vez no borra lo anterior. */
class FollowUpFeedbackTest {

    private static final SaludAccess.Actor RECEPCION = new SaludAccess.Actor(5L, Set.of("agenda|editar", "salud_followup|ver"));
    private static final SaludAccess.Actor MEDICO = new SaludAccess.Actor(4L, Set.of("*"));
    private static final SaludAccess.Actor TINO = new SaludAccess.Actor(99L, Set.of("agenda|editar"), true);

    private final FollowUp control = new FollowUp();
    private final List<FollowUpAnswer> dichas = new ArrayList<>();
    private final FollowUpService servicio = servicio();

    @Test
    void anotarOtraVezNoBorraLoQueYaHabiaContado() {
        anota(RECEPCION, "peor", " Le duele al caminar ");
        anota(TINO, "igual", null);
        anota(RECEPCION, "mejor", "Ya durmió bien");

        CajaDtos.FollowUpItem f = servicio.inbox(MEDICO, null, null).get(0);
        assertEquals(List.of("peor", "igual", "mejor"), f.answers().stream().map(a -> a.feeling()).toList());
        assertEquals("Le duele al caminar", f.answers().get(0).note());
        assertNull(f.answers().get(1).note());
        assertEquals("mejor", control.getFeeling(), "la vigente es la última");
        assertEquals("Ya durmió bien", control.getFeelingNote());
    }

    @Test
    void soloCuentaComoWhatsappLoQueContestoElPaciente() {
        anota(RECEPCION, "igual", null);
        CajaDtos.FollowUpItem f = servicio.inbox(RECEPCION, null, null).get(0);
        assertTrue(f.answered());
        assertFalse(f.answeredByWhatsapp());
        assertNull(f.answers(), "qué dijo es dato clínico");
        assertEquals(5L, dichas.get(0).getCreatedBy());

        anota(TINO, "igual", null);
        assertTrue(servicio.inbox(RECEPCION, null, null).get(0).answeredByWhatsapp());
        assertNull(dichas.get(1).getCreatedBy(), "TINO no es un usuario");
    }

    @Test
    void unaRespuestaQueNoValeNoSeGuarda() {
        assertThrows(IllegalStateException.class, () -> anota(RECEPCION, "regular", "x"));
        assertThrows(SaludForbiddenException.class,
                () -> servicio.feedback(TINO, 9L, new CajaDtos.FeedbackRequest("mejor", "4444-0000", null)));
        assertTrue(dichas.isEmpty());
    }

    private void anota(SaludAccess.Actor quien, String como, String nota) {
        servicio.feedback(quien, 9L, new CajaDtos.FeedbackRequest(como, "50255551234", nota));
    }

    private FollowUpService servicio() {
        control.setId(9L);
        control.setCompanyId(7L);
        control.setPatientId(15L);
        TenantContext tenant = new TenantContext();
        tenant.setCompanyId(7L);
        return new FollowUpService(falso(FollowUpRowRepository.class), falso(FollowUpRepository.class),
                falso(FollowUpAnswerRepository.class), tenant);
    }

    private FollowUpRow fila() {
        return new FollowUpRow() {
            @Override public Long getId() { return 9L; }
            @Override public String getPatientPhone() { return "5555-1234"; }
            @Override public LocalDate getDueOn() { return LocalDate.of(2026, 11, 13); }
            @Override public String getStatus() { return "pendiente"; }
            @Override public String getFeeling() { return control.getFeeling(); }
        };
    }

    @SuppressWarnings("unchecked")
    private <T> T falso(Class<T> tipo) {
        return (T) Proxy.newProxyInstance(tipo.getClassLoader(), new Class<?>[]{tipo}, (p, m, args) -> switch (m.getName()) {
            case "findByIdAndCompanyId" -> Optional.of(fila());
            case "findById" -> Optional.of(control);
            case "pending" -> List.of(fila());
            case "findByFollowUpIdInOrderById" -> List.copyOf(dichas);
            case "save" -> { dichas.add((FollowUpAnswer) args[0]); yield args[0]; }
            case "update" -> args[0];
            default -> throw new UnsupportedOperationException(m.getName());
        });
    }
}
