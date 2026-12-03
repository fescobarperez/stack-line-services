package com.erp_maya.inventory.service;

import com.erp_maya.company.domain.Company;
import com.erp_maya.company.repository.CompanyRepository;
import com.erp_maya.inventory.domain.InventoryAlertLog;
import com.erp_maya.inventory.dto.StockDtos;
import com.erp_maya.inventory.repository.InventoryAlertLogRepository;
import com.erp_maya.security.domain.User;
import com.erp_maya.security.repository.UserRepository;
import com.erp_maya.security.service.WhatsAppStaffRules;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.context.annotation.Value;
import io.micronaut.core.annotation.Nullable;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.MediaType;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Resumen diario de alertas de inventario por WhatsApp (fase 4b).
 *
 * Cada empresa lo enciende y lo ajusta en Configuración → Inventario (ver
 * {@link AvisoInventarioRules}). Lo reciben los usuarios activos con el
 * permiso configurado que tienen teléfono y pidieron los avisos en su
 * usuario. El ERP arma los datos y se los entrega a agents-services, que
 * escribe por el WhatsApp de la empresa con el texto o la plantilla del
 * playbook. Si el usuario contesta, TINO lo reconoce como personal.
 *
 * Uno por usuario y día (inventory_alert_log); si falla se reintenta en los
 * ciclos siguientes hasta {@link #MAX_INTENTOS} veces. Sin alertas, no se
 * manda nada.
 */
@Singleton
public class InventoryAlertNotifier {

    private static final Logger log = LoggerFactory.getLogger(InventoryAlertNotifier.class);
    static final String RUTA = "/v1/notifications/inventory";
    static final String KIND = "aviso_inventario";
    static final String CANAL = "whatsapp";
    static final int MAX_INTENTOS = 3;

    private final CompanySettingRepository settings;
    private final CompanyRepository companies;
    private final UserRepository users;
    private final InventoryAlertService alerts;
    private final InventoryAlertLogRepository logs;
    private final HttpClient agente;
    private final String apiKey;
    private final String appUrl;

    public InventoryAlertNotifier(CompanySettingRepository settings, CompanyRepository companies, UserRepository users,
                                  InventoryAlertService alerts, InventoryAlertLogRepository logs,
                                  @Client(id = "agent") HttpClient agente,
                                  @Value("${erp.agent.api-key:}") String apiKey,
                                  @Value("${erp.app-url:}") String appUrl) {
        this.settings = settings;
        this.companies = companies;
        this.users = users;
        this.alerts = alerts;
        this.logs = logs;
        this.agente = agente;
        this.apiKey = apiKey;
        this.appUrl = appUrl;
    }

    /** Un ciclo: manda el resumen a quien le toque ahora. Devuelve cuántos salieron. */
    public int enviarPendientes() {
        if (apiKey == null || apiKey.isBlank()) return 0;
        LocalDateTime ahora = LocalDateTime.now(StockService.GUATEMALA);
        int enviados = 0;
        for (CompanySetting s : settings.findBySettingKeyAndSettingValue(AvisoInventarioRules.ENABLED, "true")) {
            try {
                enviados += empresa(s.getCompanyId(), ahora);
            } catch (Exception e) {
                log.error("falló el aviso de inventario de la empresa {}", s.getCompanyId(), e);
            }
        }
        if (enviados > 0) log.info("{} aviso(s) de inventario entregado(s) por WhatsApp", enviados);
        return enviados;
    }

    private int empresa(Long companyId, LocalDateTime ahora) {
        AvisoInventarioRules.Config c = config(companyId);
        if (!AvisoInventarioRules.toca(ahora, c)) return 0;
        LocalDate hoy = ahora.toLocalDate();
        List<User> pendientes = destinatarios(companyId, c).stream().filter(u -> pendiente(companyId, u.getId(), hoy)).toList();
        if (pendientes.isEmpty()) return 0;
        List<StockDtos.AlertItem> items = AvisoInventarioRules.filtrar(alerts.alertsFor(companyId).items(), c);
        if (items.isEmpty()) return 0;
        String empresa = companies.findById(companyId).map(Company::getName).orElse("");
        int enviados = 0;
        for (User u : pendientes) {
            String notificacion = "inv-" + companyId + "-" + u.getId() + "-" + hoy;
            String error = entregar(cuerpo(notificacion, companyId, u, empresa, hoy, items));
            registrar(companyId, u.getId(), hoy, AvisoInventarioRules.resumen(items), error);
            if (error == null) enviados++;
        }
        return enviados;
    }

    /**
     * «Enviarme una prueba»: el resumen de hoy al usuario que lo pide, sin
     * esperar la hora ni dejarlo en la bitácora. Dice qué pasó.
     */
    @Transactional
    public StockDtos.AlertTestResult probar(Long companyId, Long userId) {
        if (apiKey == null || apiKey.isBlank()) {
            return new StockDtos.AlertTestResult(false, "El asistente no está configurado en este ambiente (AGENT_KEY_ERP).", null);
        }
        User u = users.findByIdAndCompanyId(userId, companyId)
                .orElseThrow(() -> new IllegalStateException("No se encontró tu usuario."));
        if (u.getPhone() == null) {
            return new StockDtos.AlertTestResult(false, "Tu usuario no tiene teléfono: agrégalo en Configuración → Usuarios.", null);
        }
        AvisoInventarioRules.Config c = config(companyId);
        List<StockDtos.AlertItem> items = AvisoInventarioRules.filtrar(alerts.alertsFor(companyId).items(), c);
        LocalDate hoy = LocalDate.now(StockService.GUATEMALA);
        String empresa = companies.findById(companyId).map(Company::getName).orElse("");
        String resumen = AvisoInventarioRules.resumen(items);
        String error = entregar(cuerpo("inv-prueba-" + companyId + "-" + userId + "-" + Instant.now().getEpochSecond(),
                companyId, u, empresa, hoy, items));
        return error == null
                ? new StockDtos.AlertTestResult(true, "Enviado por WhatsApp a tu número.", resumen)
                : new StockDtos.AlertTestResult(false, "No se pudo enviar: " + error, resumen);
    }

    // ── Apoyo ────────────────────────────────────────────────────────────

    AvisoInventarioRules.Config config(Long companyId) {
        Map<String, String> valores = new HashMap<>();
        settings.findByCompanyId(companyId).forEach(s -> valores.put(s.getSettingKey(), s.getSettingValue()));
        return AvisoInventarioRules.config(valores);
    }

    private List<User> destinatarios(Long companyId, AvisoInventarioRules.Config c) {
        return users.conAvisosWhatsapp(companyId).stream()
                .filter(u -> WhatsAppStaffRules.tienePermiso(u.getRole() == null ? null : u.getRole().getPermissions(), c.permiso()))
                .toList();
    }

    private boolean pendiente(Long companyId, Long userId, LocalDate hoy) {
        return logs.findByCompanyIdAndUserIdAndChannelAndSentOn(companyId, userId, CANAL, hoy)
                .map(l -> "fallido".equals(l.getStatus()) && l.getAttempts() < MAX_INTENTOS)
                .orElse(true);
    }

    /** null si salió; si no, el motivo. */
    private @Nullable String entregar(Map<String, Object> cuerpo) {
        try {
            var peticion = HttpRequest.POST(RUTA, cuerpo)
                    .header("X-Api-Key", apiKey)
                    .contentType(MediaType.APPLICATION_JSON_TYPE);
            agente.toBlocking().exchange(peticion, String.class);
            return null;
        } catch (Exception e) {
            String motivo = e instanceof HttpClientResponseException r
                    ? r.getStatus().getCode() + " " + r.getResponse().getBody(String.class).orElse("")
                    : e.getClass().getSimpleName() + " " + e.getMessage();
            log.warn("aviso de inventario {} no entregado: {}", cuerpo.get("notification_id"), motivo);
            return motivo.length() > 500 ? motivo.substring(0, 500) : motivo;
        }
    }

    private void registrar(Long companyId, Long userId, LocalDate hoy, String resumen, @Nullable String error) {
        InventoryAlertLog l = logs.findByCompanyIdAndUserIdAndChannelAndSentOn(companyId, userId, CANAL, hoy).orElse(null);
        boolean nuevo = l == null;
        if (nuevo) {
            l = new InventoryAlertLog();
            l.setCompanyId(companyId);
            l.setUserId(userId);
            l.setChannel(CANAL);
            l.setSentOn(hoy);
        }
        l.setAttempts(l.getAttempts() + 1);
        l.setStatus(error == null ? "enviado" : "fallido");
        l.setSummary(resumen.length() > 500 ? resumen.substring(0, 500) : resumen);
        l.setError(error);
        l.setUpdatedAt(Instant.now());
        if (nuevo) logs.save(l); else logs.update(l);
    }

    /** Lo que recibe agents-services: datos ya armados en español y hora de Guatemala. */
    Map<String, Object> cuerpo(String notificacion, Long companyId, User u, String empresa, LocalDate hoy,
                               List<StockDtos.AlertItem> items) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("userId", u.getId());
        payload.put("userName", u.getName());
        payload.put("phone", u.getPhone());
        payload.put("companyName", empresa);
        payload.put("date", AvisoInventarioRules.fecha(hoy));
        payload.put("summary", AvisoInventarioRules.resumen(items));
        payload.put("details", AvisoInventarioRules.detalle(items));
        payload.put("total", items.size());
        payload.put("link", appUrl == null || appUrl.isBlank() ? null : appUrl.replaceAll("/+$", "") + "/inventory?tab=alertas");

        Map<String, Object> cuerpo = new LinkedHashMap<>();
        cuerpo.put("notification_id", notificacion);
        cuerpo.put("tenant_id", companyId);
        cuerpo.put("kind", KIND);
        cuerpo.put("payload", payload);
        return cuerpo;
    }
}
