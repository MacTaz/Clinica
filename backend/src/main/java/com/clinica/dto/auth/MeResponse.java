package com.clinica.dto.auth;

import java.time.Instant;

/** lastLoginAt is the previous sign-in (null on the very first one), for the "Last login" line. */
public record MeResponse(String username, String fullName, String role, Long doctorId, Instant lastLoginAt,
                         Instant sessionExpiresAt, Instant absoluteExpiresAt) {
}
