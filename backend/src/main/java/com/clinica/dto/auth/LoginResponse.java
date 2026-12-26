package com.clinica.dto.auth;

/** The next sign-in step: CHANGE_PASSWORD, ENROLL_MFA or VERIFY_MFA. */
public record LoginResponse(String nextStep) {
}
