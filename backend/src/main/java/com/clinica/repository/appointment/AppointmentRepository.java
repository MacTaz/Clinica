package com.clinica.repository.appointment;

import com.clinica.model.appointment.Appointment;
import com.clinica.model.patient.Patient;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

@Repository
public interface AppointmentRepository extends JpaRepository<Appointment, Long> {

    // Retrieves all appointments for a specific doctor on a given date (used to calculate open slots)
    List<Appointment> findByDoctorIdAndAppointmentDate(Long doctorId, LocalDate appointmentDate);

    // Checks if a doctor's slot is already taken
    boolean existsByDoctorIdAndAppointmentDateAndStartTime(Long doctorId, LocalDate appointmentDate, LocalTime startTime);

    // Checks if a doctor has any appointments at all (used before deletion)
    boolean existsByDoctorId(Long doctorId);

    // Checks if a patient is already booked for a specific date and time
    boolean existsByPatientIdAndAppointmentDateAndStartTime(Long patientId, LocalDate appointmentDate, LocalTime startTime);

    // The care relationship between a doctor and a patient: any appointment, in any status
    boolean existsByDoctorIdAndPatientId(Long doctorId, Long patientId);

    // A doctor's own appointments
    List<Appointment> findByDoctorId(Long doctorId);

    // The patients a doctor is linked to (archived ones are left out of lists)
    @Query("select distinct a.patient from Appointment a where a.doctor.id = :doctorId and a.patient.archived = false")
    List<Patient> findLinkedPatients(@Param("doctorId") Long doctorId);
}
