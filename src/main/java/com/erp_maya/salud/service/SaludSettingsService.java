package com.erp_maya.salud.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.salud.domain.SaludSettings;
import com.erp_maya.salud.dto.AgendaDtos;
import com.erp_maya.salud.repository.SaludSettingsRepository;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;

import static com.erp_maya.salud.service.SaludAccess.AGENDA;
import static com.erp_maya.salud.service.SaludAccess.AGENDA_CONFIG;
import static com.erp_maya.salud.service.SaludAccess.EDITAR;
import static com.erp_maya.salud.service.SaludAccess.VER;

/** Ajustes de Salud de la empresa: recordatorios de cita y de control. */
@Singleton
public class SaludSettingsService {

    private final SaludSettingsRepository settings;
    private final TenantContext tenant;

    public SaludSettingsService(SaludSettingsRepository settings, TenantContext tenant) {
        this.settings = settings;
        this.tenant = tenant;
    }

    @Transactional
    public AgendaDtos.SettingsView get(SaludAccess.Actor actor) {
        actor.require(AGENDA, VER);
        return settings.findById(tenant.getCompanyId()).map(SaludSettingsService::toView)
                .orElse(new AgendaDtos.SettingsView(true, 24, true, 2, true, RESPONSABLE, true));
    }

    public static final String RESPONSABLE = "responsable";
    public static final String PACIENTE = "paciente";

    /** Los ajustes de la caja, sin pedir permiso: los usa la caja misma. */
    public record Billing(boolean requireSuppliesClosed, String billToDefault, boolean applyCreditDefault) {}

    @Transactional
    public Billing billing() {
        return settings.findById(tenant.getCompanyId())
                .map(s -> new Billing(s.isRequireSuppliesClosed(), s.getBillToDefault(), s.isApplyCreditDefault()))
                .orElse(new Billing(true, RESPONSABLE, true));
    }

    @Transactional
    public AgendaDtos.SettingsView save(SaludAccess.Actor actor, AgendaDtos.SettingsRequest req) {
        actor.require(AGENDA_CONFIG, EDITAR);
        Long companyId = tenant.getCompanyId();
        SaludSettings s = settings.findById(companyId).orElse(null);
        boolean nuevo = s == null;
        if (nuevo) {
            s = new SaludSettings();
            s.setCompanyId(companyId);
        }
        s.setRemindersEnabled(req.remindersEnabled());
        s.setReminderHours(AgendaRules.reminderHours(req.reminderHours()));
        if (req.controlRemindersEnabled() != null) s.setControlRemindersEnabled(req.controlRemindersEnabled());
        if (req.controlReminderDays() != null) s.setControlReminderDays(CajaRules.controlReminderDays(req.controlReminderDays()));
        if (req.requireSuppliesClosed() != null) s.setRequireSuppliesClosed(req.requireSuppliesClosed());
        if (req.applyCreditDefault() != null) s.setApplyCreditDefault(req.applyCreditDefault());
        if (req.billToDefault() != null) {
            String v = req.billToDefault().trim().toLowerCase();
            if (!RESPONSABLE.equals(v) && !PACIENTE.equals(v)) {
                throw new IllegalStateException("A quién se factura por defecto: «responsable» o «paciente».");
            }
            s.setBillToDefault(v);
        }
        return toView(nuevo ? settings.save(s) : settings.update(s));
    }

    private static AgendaDtos.SettingsView toView(SaludSettings s) {
        return new AgendaDtos.SettingsView(s.isRemindersEnabled(), s.getReminderHours(),
                s.isControlRemindersEnabled(), s.getControlReminderDays(),
                s.isRequireSuppliesClosed(), s.getBillToDefault(), s.isApplyCreditDefault());
    }
}
