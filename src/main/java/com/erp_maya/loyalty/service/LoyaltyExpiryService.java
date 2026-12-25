package com.erp_maya.loyalty.service;

import com.erp_maya.loyalty.domain.LoyaltyAccount;
import com.erp_maya.loyalty.domain.LoyaltyMovement;
import com.erp_maya.loyalty.repository.LoyaltyAccountRepository;
import com.erp_maya.loyalty.repository.LoyaltyMovementRepository;
import com.erp_maya.platform.service.SubscriptionService;
import com.erp_maya.settings.domain.CompanySetting;
import com.erp_maya.settings.repository.CompanySettingRepository;
import io.micronaut.scheduling.annotation.Scheduled;
import jakarta.inject.Singleton;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Vence los puntos de quien lleva sin comprar los meses que configuró su
 * empresa. En cero, o sin configurar, no vencen.
 */
@Singleton
public class LoyaltyExpiryService {

    private static final Logger log = LoggerFactory.getLogger(LoyaltyExpiryService.class);

    private final CompanySettingRepository settings;
    private final LoyaltyProgramService programs;
    private final SubscriptionService subscriptions;
    private final Vencimientos vencimientos;

    public LoyaltyExpiryService(CompanySettingRepository settings, LoyaltyProgramService programs,
                                SubscriptionService subscriptions, Vencimientos vencimientos) {
        this.settings = settings;
        this.programs = programs;
        this.subscriptions = subscriptions;
        this.vencimientos = vencimientos;
    }

    @Scheduled(fixedDelay = "6h", initialDelay = "5m")
    void revisar() {
        for (Long companyId : settings.findBySettingKey(LoyaltyProgramService.MESES).stream()
                .map(CompanySetting::getCompanyId).distinct().toList()) {
            try {
                int meses = programs.load(companyId).expiryMonths();
                if (meses <= 0 || !subscriptions.modules(companyId).contains(SaleLoyaltyService.MODULO)) continue;
                int cuentas = vencimientos.vencer(companyId, LocalDate.now().minusMonths(meses));
                if (cuentas > 0) log.info("vencieron los puntos de {} cuentas de la empresa {}", cuentas, companyId);
            } catch (Exception e) {
                log.error("falló el vencimiento de puntos de la empresa {}", companyId, e);
            }
        }
    }

    /** Aparte para que cada empresa corra en su propia transacción. */
    @Singleton
    public static class Vencimientos {

        private final LoyaltyAccountRepository accounts;
        private final LoyaltyMovementRepository movements;

        public Vencimientos(LoyaltyAccountRepository accounts, LoyaltyMovementRepository movements) {
            this.accounts = accounts;
            this.movements = movements;
        }

        @Transactional
        public int vencer(Long companyId, LocalDate limite) {
            // Bloqueadas: una venta en curso no pierde los puntos que está usando.
            List<Long> ids = accounts.lockInactivas(companyId, limite);
            for (Long id : ids) {
                LoyaltyAccount a = accounts.findByIdAndCompanyId(id, companyId).orElseThrow();
                LoyaltyMovement m = new LoyaltyMovement();
                m.setCompanyId(companyId);
                m.setAccount(a);
                m.setMovementType("expired");
                m.setPoints(-a.getPointsBalance());
                m.setReference("Vencidos por inactividad");
                m.setAmount(BigDecimal.ZERO);
                m.setMovementDate(LocalDate.now());
                movements.save(m);
                a.setPointsBalance(0);
            }
            return ids.size();
        }
    }
}
