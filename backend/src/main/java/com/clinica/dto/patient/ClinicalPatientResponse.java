package com.clinica.dto.patient;

import java.util.List;

/** A linked doctor's view of a patient, including the medical history. */
public record ClinicalPatientResponse(
        Long id, String name, int age, String contact, String ailment,
        String insuranceProvider,
        boolean archived,
        List<String> medicalHistory) {
}
