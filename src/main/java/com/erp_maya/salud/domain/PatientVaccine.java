package com.erp_maya.salud.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

/**
 * Vacuna aplicada (dato clínico). La anotada a mano solo tiene nombre, dosis,
 * fecha y notas. La que entra sola al cerrar los insumos de una cita guarda
 * además el producto, el lote y el renglón de insumo que la originó: esa no
 * se borra al editar el carnet; sale si se quita el renglón.
 */
@Entity
@Table(name = "salud_patient_vaccines")
public class PatientVaccine {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "patient_id", nullable = false)
    private Long patientId;

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(nullable = false)
    private String vaccine;

    private String dose;

    @Column(name = "applied_on")
    private LocalDate appliedOn;

    private String notes;

    @Column(name = "product_id")
    private Long productId;

    @Column(name = "lot_id")
    private Long lotId;

    @Column(name = "lot_code")
    private String lotCode;

    @Column(name = "lot_expiry")
    private LocalDate lotExpiry;

    @Column(name = "appointment_id")
    private Long appointmentId;

    @Column(name = "appointment_supply_id")
    private Long appointmentSupplyId;

    @Column(name = "created_by")
    private Long createdBy;

    @Column(name = "created_at")
    private Instant createdAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getPatientId() { return patientId; }
    public void setPatientId(Long patientId) { this.patientId = patientId; }

    public Long getCompanyId() { return companyId; }
    public void setCompanyId(Long companyId) { this.companyId = companyId; }

    public String getVaccine() { return vaccine; }
    public void setVaccine(String vaccine) { this.vaccine = vaccine; }

    public String getDose() { return dose; }
    public void setDose(String dose) { this.dose = dose; }

    public LocalDate getAppliedOn() { return appliedOn; }
    public void setAppliedOn(LocalDate appliedOn) { this.appliedOn = appliedOn; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public Long getProductId() { return productId; }
    public void setProductId(Long productId) { this.productId = productId; }

    public Long getLotId() { return lotId; }
    public void setLotId(Long lotId) { this.lotId = lotId; }

    public String getLotCode() { return lotCode; }
    public void setLotCode(String lotCode) { this.lotCode = lotCode; }

    public LocalDate getLotExpiry() { return lotExpiry; }
    public void setLotExpiry(LocalDate lotExpiry) { this.lotExpiry = lotExpiry; }

    public Long getAppointmentId() { return appointmentId; }
    public void setAppointmentId(Long appointmentId) { this.appointmentId = appointmentId; }

    public Long getAppointmentSupplyId() { return appointmentSupplyId; }
    public void setAppointmentSupplyId(Long appointmentSupplyId) { this.appointmentSupplyId = appointmentSupplyId; }

    public Long getCreatedBy() { return createdBy; }
    public void setCreatedBy(Long createdBy) { this.createdBy = createdBy; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    /** ¿Entró sola desde los insumos de una cita? */
    public boolean fromSupplies() { return appointmentSupplyId != null; }
}
