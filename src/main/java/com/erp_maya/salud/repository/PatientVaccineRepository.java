package com.erp_maya.salud.repository;

import com.erp_maya.salud.domain.PatientVaccine;
import io.micronaut.data.annotation.Repository;
import io.micronaut.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * Carnet de vacunas del paciente. Las anotadas a mano se reemplazan completas
 * al guardar el expediente (borrar y volver a insertar); las que entraron desde
 * los insumos de una cita se conservan.
 */
@Repository
public interface PatientVaccineRepository extends JpaRepository<PatientVaccine, Long> {

    List<PatientVaccine> findByPatientIdOrderById(Long patientId);

    /** Solo las anotadas a mano. */
    void deleteByPatientIdAndAppointmentSupplyIdIsNull(Long patientId);

    List<PatientVaccine> findByCompanyIdAndAppointmentId(Long companyId, Long appointmentId);
}
