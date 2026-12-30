package com.erp_maya.pos.service;

import com.erp_maya.common.TenantContext;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import jakarta.inject.Singleton;

/**
 * Cómo vende la caja, según Configuración → Punto de venta. Sin guardar nada queda
 * como siempre: sin crédito, y sin existencia solo se avisa.
 */
@Singleton
public class PosOptions {

    public static final String CREDITO = "pos.credit_enabled";
    public static final String CREDITO_CON_LIMITE = "pos.credit_requires_limit";
    public static final String EXISTENCIA = "pos.stock_policy";

    /** Qué hace la caja si no alcanza la existencia. */
    public enum SinExistencia {
        AVISAR, AUTORIZAR, BLOQUEAR;

        /** Un valor que no se conoce no debe parar las ventas. */
        static SinExistencia de(String guardado) {
            for (SinExistencia s : values()) if (s.name().equalsIgnoreCase(guardado.trim())) return s;
            return AVISAR;
        }
    }

    private final CompanySettingRepository settings;
    private final TenantContext tenant;

    public PosOptions(CompanySettingRepository settings, TenantContext tenant) {
        this.settings = settings;
        this.tenant = tenant;
    }

    public boolean credito() {
        return "true".equalsIgnoreCase(leer(CREDITO, "false").trim());
    }

    /** Solo a clientes con límite definido; apagado, un límite en cero es «sin límite». */
    public boolean creditoConLimite() {
        return !"false".equalsIgnoreCase(leer(CREDITO_CON_LIMITE, "true").trim());
    }

    public SinExistencia sinExistencia() {
        return SinExistencia.de(leer(EXISTENCIA, ""));
    }

    private String leer(String clave, String defecto) {
        return settings.findByCompanyIdAndSettingKey(tenant.getCompanyId(), clave)
                .map(CompanySetting::getSettingValue).orElse(defecto);
    }
}
