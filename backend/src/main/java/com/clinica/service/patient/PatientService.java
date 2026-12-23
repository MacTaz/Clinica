package com.clinica.service.patient;

import com.clinica.dto.patient.ClinicalPatientResponse;
import com.clinica.dto.patient.PatientRequest;
import com.clinica.dto.patient.PatientResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.patient.Patient;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.patient.PatientRepository;
import com.clinica.security.AuthUser;
import com.clinica.service.access.CareLink;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Patient records under role-based access (docs/SECURITY_SPEC.md 4). The front desk gets {@link PatientResponse},
 * which has no medical history; a doctor gets {@link ClinicalPatientResponse}, for linked patients only. Every
 * read and change is audited in the same transaction, without any clinical text.
 */
@Service
@Transactional
public class PatientService {

    private static final String BACKGROUND_PREFIX = "Medical Background: ";

    private final PatientRepository patientRepository;
    private final AppointmentRepository appointmentRepository;
    private final CareLink careLink;
    private final AuditService audit;
    private final Clock clock;

    public PatientService(PatientRepository patientRepository, AppointmentRepository appointmentRepository,
                          CareLink careLink, AuditService audit, Clock clock) {
        this.patientRepository = patientRepository;
        this.appointmentRepository = appointmentRepository;
        this.careLink = careLink;
        this.audit = audit;
        this.clock = clock;
    }

    // ---- front desk ---------------------------------------------------------------------------------------

    public PatientResponse registerPatient(PatientRequest request) {
        rejectMedicalBackground(request);
        if (request.name() == null || request.name().trim().isEmpty()) {
            throw new InvalidRecordDataException("Patient name is required.");
        }
        if (request.contact() == null || request.contact().trim().isEmpty()) {
            throw new InvalidRecordDataException("Contact number is required.");
        }
        if (request.age() < 0 || request.age() > 150) {
            throw new InvalidRecordDataException("Age must be between 0 and 150.");
        }

        String cleanName = normalizeName(request.name());
        String cleanContact = normalizeContact(request.contact());

        // Check for duplicate patient (same name case-insensitive and contact number)
        java.util.Optional<Patient> existing = patientRepository.findByNameIgnoreCaseAndContact(cleanName, cleanContact);
        if (existing.isPresent()) {
            Patient p = existing.get();
            if (p.getAge() == request.age()) {
                throw new InvalidRecordDataException(
                        "A patient with name '" + cleanName + "', age " + request.age() + ", and contact '" + cleanContact + "' is already registered.");
            }
            throw new InvalidRecordDataException(
                    "A patient with name '" + cleanName + "' and contact '" + cleanContact + "' is already registered.");
        }

        Patient patient = new Patient();
        patient.setName(cleanName);
        patient.setAge(request.age()); // setAge validates 0–150 range
        patient.setContact(cleanContact);
        patient.setAilment(request.ailment() != null && !request.ailment().trim().isEmpty() ? request.ailment().trim() : "None");
        patient.setInsuranceProvider(request.insuranceProvider() != null && !request.insuranceProvider().trim().isEmpty()
                ? request.insuranceProvider().trim() : null);
        Patient saved = patientRepository.save(patient);
        audit.record("PATIENT_CREATED", AuditOutcome.SUCCESS, Actor.current(), "PATIENT", saved.getId().toString(), null);
        return toResponse(saved);
    }

    public List<PatientResponse> listForFrontDesk(boolean archived) {
        List<PatientResponse> result = patientRepository.findByArchived(archived).stream().map(this::toResponse).toList();
        audit.record("PATIENT_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.current(), null, null,
                Map.of("count", result.size(), "archived", archived));
        return result;
    }

    public PatientResponse getForFrontDesk(Long id) {
        Patient patient = find(id);
        audit.record("PATIENT_RECORD_VIEWED", AuditOutcome.SUCCESS, Actor.current(), "PATIENT", id.toString(),
                Map.of("historyReturned", false));
        return toResponse(patient);
    }

    public PatientResponse updatePatient(Long id, PatientRequest request) {
        rejectMedicalBackground(request);
        Patient patient = find(id);

        String targetName = (request.name() != null && !request.name().trim().isEmpty())
                ? normalizeName(request.name())
                : patient.getName();
        String targetContact = (request.contact() != null && !request.contact().trim().isEmpty())
                ? normalizeContact(request.contact())
                : patient.getContact();

        // Check if updating causes duplicate with another patient
        java.util.Optional<Patient> existing = patientRepository.findByNameIgnoreCaseAndContact(targetName, targetContact);
        if (existing.isPresent() && !existing.get().getId().equals(id)) {
            throw new InvalidRecordDataException(
                    "Another patient with name '" + targetName + "' and contact '" + targetContact + "' already exists.");
        }

        List<String> changed = new ArrayList<>();
        if (request.name() != null && !request.name().trim().isEmpty()) {
            if (!Objects.equals(patient.getName(), targetName)) changed.add("name");
            patient.setName(targetName);
        }
        if (request.age() >= 0) {
            if (request.age() > 150) {
                throw new InvalidRecordDataException("Age must be between 0 and 150.");
            }
            if (patient.getAge() != request.age()) changed.add("age");
            patient.setAge(request.age());
        }
        if (request.contact() != null && !request.contact().trim().isEmpty()) {
            if (!Objects.equals(patient.getContact(), targetContact)) changed.add("contact");
            patient.setContact(targetContact);
        }
        if (request.ailment() != null) {
            String ailment = request.ailment().trim().isEmpty() ? "None" : request.ailment().trim();
            if (!Objects.equals(patient.getAilment(), ailment)) changed.add("ailment");
            patient.setAilment(ailment);
        }
        String insurance = request.insuranceProvider() != null && !request.insuranceProvider().trim().isEmpty()
                ? request.insuranceProvider().trim()
                : null;
        if (!Objects.equals(patient.getInsuranceProvider(), insurance)) changed.add("insuranceProvider");
        patient.setInsuranceProvider(insurance);

        Patient saved = patientRepository.save(patient);
        audit.record("PATIENT_UPDATED", AuditOutcome.SUCCESS, Actor.current(), "PATIENT", id.toString(),
                Map.of("fields", changed)); // which fields changed, never their values
        return toResponse(saved);
    }

    public PatientResponse archivePatient(AuthUser caller, Long id) {
        Patient patient = find(id);
        patient.archive(caller.id(), Instant.now(clock).truncatedTo(ChronoUnit.MILLIS));
        audit.record("PATIENT_ARCHIVED", AuditOutcome.SUCCESS, Actor.of(caller), "PATIENT", id.toString(), null);
        return toResponse(patientRepository.save(patient));
    }

    public PatientResponse restorePatient(AuthUser caller, Long id) {
        Patient patient = find(id);
        patient.restore();
        audit.record("PATIENT_RESTORED", AuditOutcome.SUCCESS, Actor.of(caller), "PATIENT", id.toString(), null);
        return toResponse(patientRepository.save(patient));
    }

    // ---- doctors: linked patients only ---------------------------------------------------------------------

    public List<ClinicalPatientResponse> listForDoctor(AuthUser caller) {
        Long doctorId = careLink.requireDoctorId(caller);
        List<ClinicalPatientResponse> result =
                appointmentRepository.findLinkedPatients(doctorId).stream().map(this::toClinicalResponse).toList();
        audit.record("PATIENT_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), null, null,
                Map.of("count", result.size(), "linkedOnly", true));
        return result;
    }

    public ClinicalPatientResponse getForDoctor(AuthUser caller, Long id) {
        careLink.requireLinked(caller, id);
        Patient patient = find(id);
        audit.record("PATIENT_RECORD_VIEWED", AuditOutcome.SUCCESS, Actor.of(caller), "PATIENT", id.toString(),
                Map.of("historyReturned", true));
        return toClinicalResponse(patient);
    }

    public ClinicalPatientResponse addMedicalHistory(AuthUser caller, Long id, String entry) {
        careLink.requireLinked(caller, id);
        Patient patient = find(id);
        patient.addHistoryEntry(entry.trim());
        audit.record("MEDICAL_HISTORY_APPENDED", AuditOutcome.SUCCESS, Actor.of(caller), "PATIENT", id.toString(), null);
        return toClinicalResponse(patientRepository.save(patient));
    }

    /** Sets, replaces or (when blank) clears the single background entry. */
    public ClinicalPatientResponse setMedicalBackground(AuthUser caller, Long id, String background) {
        careLink.requireLinked(caller, id);
        Patient patient = find(id);
        String newBg = background == null ? "" : background.trim();
        List<String> history = patient.getMedicalHistory();
        int bgIdx = -1;
        for (int i = 0; i < history.size(); i++) {
            if (history.get(i).startsWith("Medical Background:") || history.get(i).startsWith("Initial Background:")) {
                bgIdx = i;
                break;
            }
        }
        if (!newBg.isEmpty()) {
            if (bgIdx >= 0) {
                history.set(bgIdx, BACKGROUND_PREFIX + newBg);
            } else {
                history.add(0, BACKGROUND_PREFIX + newBg);
            }
        } else if (bgIdx >= 0) {
            history.remove(bgIdx);
        }
        patient.setMedicalHistory(history);
        audit.record("MEDICAL_BACKGROUND_SET", AuditOutcome.SUCCESS, Actor.of(caller), "PATIENT", id.toString(), null);
        return toClinicalResponse(patientRepository.save(patient));
    }

    // ---- helpers ------------------------------------------------------------------------------------------

    /** Clinical text is a doctor's to write; the front desk request must not carry it (spec 8.2, open decision D2). */
    private void rejectMedicalBackground(PatientRequest request) {
        if (request.medicalBackground() != null && !request.medicalBackground().trim().isEmpty()) {
            throw new InvalidRecordDataException("Medical background can only be recorded by the treating doctor.");
        }
    }

    private Patient find(Long id) {
        return patientRepository.findById(id).orElseThrow(() -> new ResourceNotFoundException("Patient not found"));
    }

    private String normalizeName(String name) {
        if (name == null) return null;
        return name.trim().replaceAll("\\s+", " ");
    }

    private String normalizeContact(String contact) {
        if (contact == null) return null;
        return contact.trim();
    }

    private PatientResponse toResponse(Patient patient) {
        return new PatientResponse(patient.getId(), patient.getName(), patient.getAge(), patient.getContact(),
                patient.getAilment(), patient.getInsuranceProvider(), patient.isArchived());
    }

    private ClinicalPatientResponse toClinicalResponse(Patient patient) {
        return new ClinicalPatientResponse(patient.getId(), patient.getName(), patient.getAge(), patient.getContact(),
                patient.getAilment(), patient.getInsuranceProvider(), patient.isArchived(), patient.getMedicalHistory());
    }
}
