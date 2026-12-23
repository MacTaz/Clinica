package com.clinica.dto.patient;

/**
 * What the front desk sees of a patient. There is no medical history here by design: the field does not exist
 * in this type, so no code path can leak it (docs/SECURITY_SPEC.md 4.1).
 */
public record PatientResponse(
        Long id, String name, int age, String contact, String ailment,
        String insuranceProvider,
        boolean archived) {
}
