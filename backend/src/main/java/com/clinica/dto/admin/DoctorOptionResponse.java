package com.clinica.dto.admin;

/** The minimum an admin needs to link an account to a doctor: no contact details, no schedule. */
public record DoctorOptionResponse(Long id, String name) {
}
