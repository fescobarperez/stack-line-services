package com.erp_maya.marketing.repository;

import com.erp_maya.marketing.domain.PromotionUsage;
import io.micronaut.data.annotation.Query;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;

@Repository
public interface PromotionUsageRepository extends JpaRepository<PromotionUsage, Long> {

    List<PromotionUsage> findByCompanyId(Long companyId);

    /** Al anular la venta, sus usos de promoción dejan de contar. */
    void deleteByCompanyIdAndSaleId(Long companyId, Long saleId);

    /**
     * [promotionId, usos, ahorroTotal, tickets, usosDelMes, usosDelMesAnterior] por promoción.
     * Los dos últimos cuentan desde {@code month}, y desde {@code prevMonth} hasta
     * {@code prevCutoff} sin incluirlo.
     */
    @Query("SELECT u.promotionId, COUNT(u), COALESCE(SUM(u.amountSaved), 0), COUNT(DISTINCT u.saleId), "
            + "SUM(CASE WHEN u.createdAt >= :month THEN 1 ELSE 0 END), "
            + "SUM(CASE WHEN u.createdAt >= :prevMonth AND u.createdAt < :prevCutoff THEN 1 ELSE 0 END) "
            + "FROM PromotionUsage u WHERE u.companyId = :companyId GROUP BY u.promotionId")
    List<Object[]> aggregateByPromotion(Long companyId, Instant month, Instant prevMonth, Instant prevCutoff);
}
