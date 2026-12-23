package com.clinica.service.access;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.doctor.DoctorRepository;
import com.clinica.repository.user.UserRepository;
import com.clinica.security.AuthUser;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * Object-level access for doctors (docs/SECURITY_SPEC.md 4.2): a doctor reaches a patient only while at least one
 * appointment links them, in any status and with no expiry. The doctor is always taken from the account in the
 * database, never from an id the client sent. A disabled account, or one with a missing or deleted doctor link,
 * is denied everything.
 */
@Component
public class CareLink {

    private static final String DENIED = "You do not have permission to perform this action.";

    private final UserRepository users;
    private final DoctorRepository doctors;
    private final AppointmentRepository appointments;

    public CareLink(UserRepository users, DoctorRepository doctors, AppointmentRepository appointments) {
        this.users = users;
        this.doctors = doctors;
        this.appointments = appointments;
    }

    /** The doctor record behind this signed-in doctor, or AccessDeniedException. */
    public Long requireDoctorId(AuthUser caller) {
        if (caller.role() != Role.DOCTOR) {
            throw new AccessDeniedException(DENIED);
        }
        User account = users.findById(caller.id()).orElseThrow(() -> new AccessDeniedException(DENIED));
        Long doctorId = account.getDoctorId();
        if (!account.isEnabled() || account.getRole() != Role.DOCTOR || doctorId == null || !doctors.existsById(doctorId)) {
            throw new AccessDeniedException(DENIED);
        }
        return doctorId;
    }

    /** Denies with 403 for a patient that is not linked and for one that does not exist, so ids reveal nothing. */
    public Long requireLinked(AuthUser caller, Long patientId) {
        Long doctorId = requireDoctorId(caller);
        if (!appointments.existsByDoctorIdAndPatientId(doctorId, patientId)) {
            throw new AccessDeniedException(DENIED);
        }
        return doctorId;
    }
}
