package com.clinica.service.audit;

import com.clinica.model.user.User;
import com.clinica.security.AuthUser;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/** Who an audit row is about; all null for an anonymous caller. */
public record Actor(Long id, String username, String role) {

    public static final Actor ANONYMOUS = new Actor(null, null, null);

    public static Actor of(User user) {
        return new Actor(user.getId(), user.getUsername(), user.getRole().name());
    }

    public static Actor of(AuthUser user) {
        return new Actor(user.id(), user.username(), user.role().name());
    }

    /** The authenticated user of the current request, or ANONYMOUS. */
    public static Actor current() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser user ? of(user) : ANONYMOUS;
    }
}
