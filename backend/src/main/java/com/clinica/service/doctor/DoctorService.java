package com.clinica.service.doctor;

import com.clinica.dto.doctor.DoctorRequest;
import com.clinica.dto.doctor.DoctorResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.exception.ResourceInUseException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.doctor.Doctor;
import com.clinica.repository.user.UserRepository;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import com.clinica.model.doctor.DoctorSchedule;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.doctor.DoctorRepository;
import java.time.DayOfWeek;
import java.time.LocalTime;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Owns all doctor business logic: registration, listing, and deletion.
 * The controller layer only routes HTTP — it never touches repositories or entities directly.
 */
@Service
@Transactional
public class DoctorService {

    private final DoctorRepository doctorRepository;
    private final AppointmentRepository appointmentRepository;
    private final UserRepository userRepository;
    private final AuditService audit;

    public DoctorService(DoctorRepository doctorRepository,
                         AppointmentRepository appointmentRepository,
                         UserRepository userRepository,
                         AuditService audit) {
        this.doctorRepository = doctorRepository;
        this.appointmentRepository = appointmentRepository;
        this.userRepository = userRepository;
        this.audit = audit;
    }

    /**
     * Maps the incoming DTO to a Doctor entity, persists it, and returns
     * a response DTO. All DTO-level constraints (@NotBlank, @NotEmpty, etc.)
     * are already validated by @Valid in the controller before this runs.
     */
    public DoctorResponse registerDoctor(DoctorRequest request) {
        if (request.name() == null || request.name().trim().isEmpty()) {
            throw new InvalidRecordDataException("Doctor name is required.");
        }
        if (request.contact() == null || request.contact().trim().isEmpty()) {
            throw new InvalidRecordDataException("Contact number is required.");
        }
        if (request.age() < 0 || request.age() > 150) {
            throw new InvalidRecordDataException("Age must be between 0 and 150.");
        }
        String cleanName = normalizeName(request.name());
        String cleanContact = normalizeContact(request.contact());

        if (doctorRepository.existsByNameIgnoreCaseAndContact(cleanName, cleanContact)) {
            throw new InvalidRecordDataException(
                    "A doctor with name '" + cleanName + "' and contact '" + cleanContact + "' is already registered.");
        }
        if (doctorRepository.existsByNameIgnoreCase(cleanName)) {
            throw new InvalidRecordDataException(
                    "A doctor named '" + cleanName + "' is already registered.");
        }

        Doctor doctor = new Doctor();
        doctor.setName(cleanName);
        doctor.setAge(request.age());             // Person.setAge validates 0–150
        doctor.setContact(cleanContact);

        List<DoctorSchedule> schedules = request.schedules().stream().map(s -> {
            DoctorSchedule schedule = new DoctorSchedule();
            schedule.setDayOfWeek(DayOfWeek.valueOf(s.dayOfWeek().toUpperCase()));
            schedule.setStartTime(LocalTime.parse(s.startTime()));
            schedule.setEndTime(LocalTime.parse(s.endTime()));
            return schedule;
        }).collect(Collectors.toList());

        for (int i = 0; i < schedules.size(); i++) {
            DoctorSchedule s1 = schedules.get(i);
            if (!s1.getStartTime().isBefore(s1.getEndTime())) {
                throw new InvalidRecordDataException(
                        "Schedule row #" + (i + 1) + ": Start time (" + s1.getStartTime() + ") must be earlier than End time (" + s1.getEndTime() + ").");
            }
            for (int j = i + 1; j < schedules.size(); j++) {
                DoctorSchedule s2 = schedules.get(j);
                if (s1.getDayOfWeek() == s2.getDayOfWeek()) {
                    boolean overlaps = s1.getStartTime().isBefore(s2.getEndTime()) && s2.getStartTime().isBefore(s1.getEndTime());
                    if (overlaps) {
                        throw new InvalidRecordDataException(
                                "Duplicate or overlapping schedule for " + s1.getDayOfWeek() + " (" + s1.getStartTime() + "–" + s1.getEndTime() + " and " + s2.getStartTime() + "–" + s2.getEndTime() + "). Schedules cannot repeat or overlap.");
                    }
                }
            }
        }

        // setSchedule links the bidirectional doctor <-> schedule relationship
        doctor.setSchedule(schedules);
        Doctor saved = doctorRepository.save(doctor);
        audit.record("DOCTOR_CREATED", AuditOutcome.SUCCESS, Actor.current(), "DOCTOR", saved.getId().toString(), null);
        return toResponse(saved);
    }

    public List<DoctorResponse> getAllDoctors() {
        List<DoctorResponse> result = doctorRepository.findAll().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
        audit.record("DOCTOR_LIST_VIEWED", AuditOutcome.SUCCESS, Actor.current(), null, null,
                Map.of("count", result.size()));
        return result;
    }

    public DoctorResponse updateDoctor(Long id, DoctorRequest request) {
        Doctor doctor = doctorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Doctor not found"));

        String targetName = (request.name() != null && !request.name().trim().isEmpty())
                ? normalizeName(request.name())
                : doctor.getName();
        String targetContact = (request.contact() != null && !request.contact().trim().isEmpty())
                ? normalizeContact(request.contact())
                : doctor.getContact();

        // Check if updating results in duplicate name
        java.util.Optional<Doctor> existingByName = doctorRepository.findByNameIgnoreCase(targetName);
        if (existingByName.isPresent() && !existingByName.get().getId().equals(id)) {
            throw new InvalidRecordDataException(
                    "Another doctor named '" + targetName + "' is already registered.");
        }

        // Check if updating results in duplicate name & contact
        java.util.Optional<Doctor> existingByContact = doctorRepository.findByNameIgnoreCaseAndContact(targetName, targetContact);
        if (existingByContact.isPresent() && !existingByContact.get().getId().equals(id)) {
            throw new InvalidRecordDataException(
                    "Another doctor with name '" + targetName + "' and contact '" + targetContact + "' already exists.");
        }

        List<String> changed = new ArrayList<>();
        if (request.name() != null && !request.name().trim().isEmpty()) {
            if (!Objects.equals(doctor.getName(), targetName)) changed.add("name");
            doctor.setName(targetName);
        }
        if (request.age() > 0) {
            if (request.age() > 150) {
                throw new InvalidRecordDataException("Age must be between 0 and 150.");
            }
            if (doctor.getAge() != request.age()) changed.add("age");
            doctor.setAge(request.age());
        }
        if (request.contact() != null && !request.contact().trim().isEmpty()) {
            if (!Objects.equals(doctor.getContact(), targetContact)) changed.add("contact");
            doctor.setContact(targetContact);
        }
        boolean scheduleChanged = false;

        if (request.schedules() != null) {
            List<DoctorSchedule> schedules = request.schedules().stream().map(s -> {
                DoctorSchedule schedule = new DoctorSchedule();
                schedule.setDayOfWeek(DayOfWeek.valueOf(s.dayOfWeek().toUpperCase()));
                schedule.setStartTime(LocalTime.parse(s.startTime()));
                schedule.setEndTime(LocalTime.parse(s.endTime()));
                return schedule;
            }).collect(Collectors.toList());

            for (int i = 0; i < schedules.size(); i++) {
                DoctorSchedule s1 = schedules.get(i);
                if (!s1.getStartTime().isBefore(s1.getEndTime())) {
                    throw new InvalidRecordDataException(
                            "Schedule row #" + (i + 1) + ": Start time (" + s1.getStartTime() + ") must be earlier than End time (" + s1.getEndTime() + ").");
                }
                for (int j = i + 1; j < schedules.size(); j++) {
                    DoctorSchedule s2 = schedules.get(j);
                    if (s1.getDayOfWeek() == s2.getDayOfWeek()) {
                        boolean overlaps = s1.getStartTime().isBefore(s2.getEndTime()) && s2.getStartTime().isBefore(s1.getEndTime());
                        if (overlaps) {
                            throw new InvalidRecordDataException(
                                    "Duplicate or overlapping schedule for " + s1.getDayOfWeek() + " (" + s1.getStartTime() + "–" + s1.getEndTime() + " and " + s2.getStartTime() + "–" + s2.getEndTime() + "). Schedules cannot repeat or overlap.");
                        }
                    }
                }
            }
            java.util.Set<String> before = doctor.getSchedule().stream()
                    .map(s -> s.getDayOfWeek() + " " + s.getStartTime() + " " + s.getEndTime())
                    .collect(Collectors.toSet());
            java.util.Set<String> after = schedules.stream()
                    .map(s -> s.getDayOfWeek() + " " + s.getStartTime() + " " + s.getEndTime())
                    .collect(Collectors.toSet());
            scheduleChanged = !before.equals(after);
            doctor.setSchedule(schedules);
        }

        Doctor saved = doctorRepository.save(doctor);
        String target = id.toString();
        if (!changed.isEmpty()) {
            audit.record("DOCTOR_UPDATED", AuditOutcome.SUCCESS, Actor.current(), "DOCTOR", target, Map.of("fields", changed));
        }
        if (scheduleChanged) {
            audit.record("DOCTOR_SCHEDULE_CHANGED", AuditOutcome.SUCCESS, Actor.current(), "DOCTOR", target, null);
        }
        return toResponse(saved);
    }

    public void deleteDoctor(Long id) {
        Doctor doctor = doctorRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Doctor not found"));

        // Per API_CONTRACT.md: 409 if doctor still has appointments
        if (appointmentRepository.existsByDoctorId(id)) {
            throw new ResourceInUseException("Cannot delete doctor with existing appointments.");
        }
        // A doctor account without a doctor record would be left dangling: switch it off (spec 9.1).
        userRepository.findByDoctorId(id).ifPresent(account -> {
            account.setEnabled(false);
            audit.record("USER_DISABLED", AuditOutcome.SUCCESS, Actor.current(), "USER", account.getId().toString(),
                    Map.of("reason", "doctor_deleted"));
        });
        doctorRepository.delete(doctor);
        audit.record("DOCTOR_DELETED", AuditOutcome.SUCCESS, Actor.current(), "DOCTOR", id.toString(), null);
    }

    // Converts a saved Doctor entity to the response DTO sent to the frontend.
    private DoctorResponse toResponse(Doctor doctor) {
        List<DoctorResponse.ScheduleBlock> scheduleBlocks = doctor.getSchedule().stream()
                .map(s -> new DoctorResponse.ScheduleBlock(
                        s.getId(),
                        s.getDayOfWeek().name(),
                        s.getStartTime().toString(),
                        s.getEndTime().toString()
                ))
                .collect(Collectors.toList());

        return new DoctorResponse(
                doctor.getId(),
                doctor.getName(),
                doctor.getAge(),
                doctor.getContact(),
                scheduleBlocks
        );
    }

    private String normalizeName(String name) {
        if (name == null) return null;
        return name.trim().replaceAll("\\s+", " ");
    }

    private String normalizeContact(String contact) {
        if (contact == null) return null;
        return contact.trim();
    }
}