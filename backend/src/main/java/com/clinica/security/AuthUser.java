package com.clinica.security;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;

/**
 * The authenticated principal kept in the session. Identity (and the one-session-per-user rule) is by id only,
 * so a renamed or re-linked account is still the same principal.
 */
public record AuthUser(Long id, String username, String fullName, Role role, Long doctorId) {

    public static AuthUser of(User user) {
        return new AuthUser(user.getId(), user.getUsername(), user.getFullName(), user.getRole(), user.getDoctorId());
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof AuthUser that && id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }
}
