package com.erp_maya.inventory.repository;

import com.erp_maya.inventory.domain.InventoryAlertLog;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.Optional;

@Repository
public interface InventoryAlertLogRepository extends JpaRepository<InventoryAlertLog, Long> {

    Optional<InventoryAlertLog> findByCompanyIdAndUserIdAndChannelAndSentOn(Long companyId, Long userId,
                                                                            String channel, LocalDate sentOn);
}
