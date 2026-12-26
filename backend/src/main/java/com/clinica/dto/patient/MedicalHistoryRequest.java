package com.clinica.dto.patient;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record MedicalHistoryRequest(@NotBlank @Size(max = 2000) String entry) {
}
