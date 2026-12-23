package com.clinica.service.appointment;

import com.clinica.dto.appointment.AppointmentRequest;
import com.clinica.dto.appointment.AppointmentResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.exception.SlotUnavailableException;
import com.clinica.dto.appointment.DoctorAvailability;
import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.doctor.Doctor;
import com.clinica.model.patient.Patient;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.Role;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.doctor.DoctorRepository;
import com.clinica.repository.patient.PatientRepository;
import com.clinica.repository.payment.PaymentRepository;
import com.clinica.security.AuthUser;
import com.clinica.service.access.CareLink;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.List;

@Service
@Transactional
public class AppointmentService {

    private final AvailabilityService availabilityService;
    private final AppointmentRepository appointmentRepository;
    private final PatientRepository patientRepository;
    private final DoctorRepository doctorRepository;
    private final PaymentRepository paymentRepository;
    private final CareLink careLink;
    private final AuditService audit;

    public AppointmentService(AvailabilityService availabilityService,
                              AppointmentRepository appointmentRepository,
                              PatientRepository patientRepository,
                              DoctorRepository doctorRepository,
                              PaymentRepository paymentRepository,
                              CareLink careLink,
                              AuditService audit) {
        this.availabilityService = availabilityService;
        this.appointmentRepository = appointmentRepository;
        this.patientRepository = patientRepository;
        this.doctorRepository = doctorRepository;
        this.paymentRepository = paymentRepository;
        this.careLink = careLink;
        this.audit = audit;
    }

    public List<DoctorAvailability> viewAvailability(LocalDate date) {
        List<DoctorAvailability> result = availabilityService.getAvailableDoctors(date);
        audit.record("AVAILABILITY_VIEWED", AuditOutcome.SUCCESS, Actor.current(), null, null,
                Map.of("date", date.toString()));
        return result;
    }

    // Per API_CONTRACT.md: POST /appointments → 201 + Appointment, 400 invalid, 409 slot taken
    public AppointmentResponse bookAppointment(AppointmentRequest request) {
        // Validate date is not in the past
        if (request.appointmentDate().isBefore(LocalDate.now())) {
            throw new InvalidRecordDataException("Appointment date cannot be in the past.");
        }

        // Validate patient exists
        Patient patient = patientRepository.findById(request.patientId())
                .orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
        if (patient.isArchived()) {
            throw new InvalidRecordDataException("This patient is archived. Restore the patient before booking.");
        }

        // Validate doctor exists
        Doctor doctor = doctorRepository.findById(request.doctorId())
                .orElseThrow(() -> new ResourceNotFoundException("Doctor not found"));

        // Edge case: A doctor cannot be both attending doctor and patient in the same appointment
        if (patient.getName().trim().equalsIgnoreCase(doctor.getName().trim())
                && patient.getContact().trim().equalsIgnoreCase(doctor.getContact().trim())) {
            throw new InvalidRecordDataException("A doctor cannot book an appointment with themselves.");
        }

        // Validate the requested time falls within the doctor's schedule for that day
        boolean withinSchedule = doctor.getSchedule().stream().anyMatch(block ->
                block.getDayOfWeek().equals(request.appointmentDate().getDayOfWeek())
                && !request.startTime().isBefore(block.getStartTime())
                && request.startTime().plusMinutes(30).compareTo(block.getEndTime()) <= 0
        );
        if (!withinSchedule) {
            throw new InvalidRecordDataException("Requested time is outside the doctor's schedule.");
        }

        // Re-check the slot is still open right before saving (400 → 409 per contract)
        if (!availabilityService.isSlotOpen(doctor, request.appointmentDate(), request.startTime())) {
            throw new SlotUnavailableException("This time slot is already booked.");
        }

        // Prevent the same patient from being double-booked at the same date + time
        if (appointmentRepository.existsByPatientIdAndAppointmentDateAndStartTime(
                request.patientId(), request.appointmentDate(), request.startTime())) {
            throw new SlotUnavailableException("Patient already has an appointment at this date and time.");
        }

        // If ailment specified during appointment booking, update patient ailment and history
        if (request.ailment() != null && !request.ailment().trim().isEmpty()) {
            patient.setAilment(request.ailment().trim());
            patient.addHistoryEntry(request.appointmentDate() + " (" + request.startTime() + " with " + doctor.getName() + "): " + request.ailment().trim());
            patientRepository.save(patient);
        }

        Appointment appointment = new Appointment();
        appointment.setPatient(patient);
        appointment.setDoctor(doctor);
        appointment.setAppointmentDate(request.appointmentDate());
        appointment.setStartTime(request.startTime());
        appointment.setStatus(AppointmentStatus.SCHEDULED);
        if (request.paymentMethod() == null) {
            throw new InvalidRecordDataException("Payment method is required when booking an appointment.");
        }
        appointment.setPaymentMethod(request.paymentMethod());
        appointment.setAilment(request.ailment() != null && !request.ailment().trim().isEmpty() ? request.ailment().trim() : "General Consultation");

        Appointment saved = appointmentRepository.save(appointment);
        // Ids only: a booking followed by that doctor opening the record is what makes odd linking visible.
        audit.record("APPOINTMENT_BOOKED", AuditOutcome.SUCCESS, Actor.current(), "APPOINTMENT",
                saved.getId().toString(), Map.of("patientId", patient.getId(), "doctorId", doctor.getId()));
        return toResponse(saved);
    }

    // Front desk sees every appointment; a doctor sees only their own.
    public List<AppointmentResponse> getAppointments(AuthUser caller) {
        boolean own = caller.role() == Role.DOCTOR;
        List<Appointment> rows = own
                ? appointmentRepository.findByDoctorId(careLink.requireDoctorId(caller))
                : appointmentRepository.findAll();
        audit.record("APPOINTMENT_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null,
                Map.of("count", rows.size(), "scope", own ? "own" : "all"));
        return rows.stream().map(this::toResponse).toList();
    }

    // PATCH /appointments/{id}/complete → marks appointment as COMPLETED, enabling payment recording
    // Front desk: any appointment. Doctor: only their own, and another doctor's id reads as a 403, not a 404.
    public AppointmentResponse completeAppointment(AuthUser caller, Long appointmentId) {
        Appointment appointment = appointmentRepository.findById(appointmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));
        if (caller.role() == Role.DOCTOR
                && !appointment.getDoctor().getId().equals(careLink.requireDoctorId(caller))) {
            throw new AccessDeniedException("You do not have permission to perform this action.");
        }
        if (appointment.getStatus() == AppointmentStatus.COMPLETED) {
            throw new InvalidRecordDataException("Appointment is already marked as completed.");
        }
        if (appointment.getStatus() == AppointmentStatus.PAID) {
            throw new InvalidRecordDataException("A paid appointment cannot be marked as completed again.");
        }
        appointment.setStatus(AppointmentStatus.COMPLETED);
        AppointmentResponse response = toResponse(appointmentRepository.save(appointment));
        audit.record("APPOINTMENT_COMPLETED", AuditOutcome.SUCCESS, Actor.of(caller), "APPOINTMENT",
                appointmentId.toString(), null);
        return response;
    }

    // Per API_CONTRACT.md: DELETE /appointments/{id} → 204, also deletes its payment if any
    public void cancelAppointment(Long appointmentId) {
        Appointment appointment = appointmentRepository.findById(appointmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Appointment not found"));
        // Open decision D1: cancelling still hard-deletes, so record what is being destroyed.
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("priorStatus", appointment.getStatus().name());
        details.put("hadPayment", paymentRepository.findByAppointmentId(appointmentId).isPresent());
        audit.record("APPOINTMENT_CANCELLED", AuditOutcome.SUCCESS, Actor.current(), "APPOINTMENT",
                appointmentId.toString(), details);
        // Payment has FK on appointment_id — cascade delete handles it per DATA_MODEL.md
        appointmentRepository.deleteById(appointmentId);
    }

    private AppointmentResponse toResponse(Appointment appointment) {
        return new AppointmentResponse(
                appointment.getId(),
                new AppointmentResponse.PersonRef(
                        appointment.getPatient().getId(),
                        appointment.getPatient().getName()
                ),
                new AppointmentResponse.PersonRef(
                        appointment.getDoctor().getId(),
                        appointment.getDoctor().getName()
                ),
                appointment.getAppointmentDate(),
                appointment.getStartTime(),
                appointment.getAilment() != null ? appointment.getAilment() : "General Consultation",
                appointment.getStatus().name(),
                appointment.getPaymentMethod() != null ? appointment.getPaymentMethod().name() : null
        );
    }
}
