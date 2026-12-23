package com.clinica.controller.patient;

import com.clinica.dto.patient.ClinicalPatientResponse;
import com.clinica.dto.patient.MedicalBackgroundRequest;
import com.clinica.dto.patient.MedicalHistoryRequest;
import com.clinica.dto.patient.PatientRequest;
import com.clinica.dto.patient.PatientResponse;
import com.clinica.model.user.Role;
import com.clinica.security.AuthUser;
import com.clinica.service.patient.PatientService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Thin HTTP adapter. The same list and detail URLs answer both roles with different shapes: the front desk gets
 * PatientResponse (no medical history), a doctor gets ClinicalPatientResponse for linked patients only.
 * There is no delete endpoint: patients are archived (docs/SECURITY_SPEC.md 8.2).
 */
@RestController
@RequestMapping("/api/patients")
public class PatientController {

    private final PatientService patientService;

    public PatientController(PatientService patientService) {
        this.patientService = patientService;
    }

    @PostMapping
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public ResponseEntity<PatientResponse> createPatient(@Valid @RequestBody PatientRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(patientService.registerPatient(request));
    }

    @GetMapping
    @PreAuthorize("hasAnyRole('RECEPTIONIST','DOCTOR')")
    public ResponseEntity<?> getAllPatients(@AuthenticationPrincipal AuthUser caller,
                                            @RequestParam(defaultValue = "false") boolean archived) {
        if (caller.role() == Role.DOCTOR) {
            return ResponseEntity.ok(patientService.listForDoctor(caller));
        }
        return ResponseEntity.ok(patientService.listForFrontDesk(archived));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('RECEPTIONIST','DOCTOR')")
    public ResponseEntity<?> getPatientById(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        if (caller.role() == Role.DOCTOR) {
            return ResponseEntity.ok(patientService.getForDoctor(caller, id));
        }
        return ResponseEntity.ok(patientService.getForFrontDesk(id));
    }

    @PostMapping("/{id}/history")
    @PreAuthorize("hasRole('DOCTOR')")
    public ResponseEntity<ClinicalPatientResponse> addMedicalHistory(
            @AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
            @Valid @RequestBody MedicalHistoryRequest body) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(patientService.addMedicalHistory(caller, id, body.entry()));
    }

    @PutMapping("/{id}/medical-background")
    @PreAuthorize("hasRole('DOCTOR')")
    public ClinicalPatientResponse setMedicalBackground(
            @AuthenticationPrincipal AuthUser caller, @PathVariable Long id,
            @Valid @RequestBody MedicalBackgroundRequest body) {
        return patientService.setMedicalBackground(caller, id, body.background());
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public ResponseEntity<PatientResponse> updatePatient(
            @PathVariable Long id, @Valid @RequestBody PatientRequest request) {
        return ResponseEntity.ok(patientService.updatePatient(id, request));
    }

    @PatchMapping("/{id}/archive")
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public PatientResponse archivePatient(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return patientService.archivePatient(caller, id);
    }

    @PatchMapping("/{id}/restore")
    @PreAuthorize("hasRole('RECEPTIONIST')")
    public PatientResponse restorePatient(@AuthenticationPrincipal AuthUser caller, @PathVariable Long id) {
        return patientService.restorePatient(caller, id);
    }
}
