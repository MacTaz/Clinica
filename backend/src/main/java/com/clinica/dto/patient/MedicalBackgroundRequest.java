package com.clinica.dto.patient;

import jakarta.validation.constraints.Size;

/** A blank background clears it. */
public record MedicalBackgroundRequest(@Size(max = 2000) String background) {
}
