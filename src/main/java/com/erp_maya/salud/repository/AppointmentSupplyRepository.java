package com.erp_maya.salud.repository;

import com.erp_maya.salud.domain.AppointmentSupply;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface AppointmentSupplyRepository extends JpaRepository<AppointmentSupply, Long> {

    Optional<AppointmentSupply> findByIdAndCompanyId(Long id, Long companyId);

    List<AppointmentSupply> findByAppointmentIdAndCompanyIdOrderById(Long appointmentId, Long companyId);

    /** Los renglones de varias citas (reporte de consumo). */
    List<AppointmentSupply> findByCompanyIdAndAppointmentIdIn(Long companyId, Collection<Long> appointmentIds);
}
