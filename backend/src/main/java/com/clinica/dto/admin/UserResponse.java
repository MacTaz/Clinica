package com.clinica.dto.admin;

import com.clinica.model.user.User;
import java.time.Instant;

/** What the admin sees of an account: never the password hash or the authenticator secret. */
public record UserResponse(Long id, String username, String fullName, String role, Long doctorId, boolean enabled,
                           boolean mustChangePassword, boolean mfaEnabled, Instant lockedUntil, Instant lastLoginAt) {

    public static UserResponse of(User user) {
        return new UserResponse(user.getId(), user.getUsername(), user.getFullName(), user.getRole().name(),
                user.getDoctorId(), user.isEnabled(), user.isMustChangePassword(), user.isMfaEnabled(),
                user.getLockedUntil(), user.getLastLoginAt());
    }
}
