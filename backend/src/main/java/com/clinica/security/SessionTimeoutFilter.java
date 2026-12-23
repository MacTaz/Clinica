package com.clinica.security;

import com.clinica.model.audit.AuditOutcome;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Enforces the 8 hour absolute timeout and tells the browser when the idle window ends
 * (docs/SECURITY_SPEC.md 6). Built by SecurityConfig, not a bean, so it only runs inside the security chain.
 */
public class SessionTimeoutFilter extends OncePerRequestFilter {

    public static final String EXPIRES_HEADER = "X-Session-Expires-At";

    private final AuditService audit;
    private final Clock clock;
    private final Duration absoluteTimeout;

    public SessionTimeoutFilter(AuditService audit, Clock clock, Duration absoluteTimeout) {
        this.audit = audit;
        this.clock = clock;
        this.absoluteTimeout = absoluteTimeout;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        HttpSession session = request.getSession(false);
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();

        if (session != null && auth != null && auth.getPrincipal() instanceof AuthUser user) {
            Instant authTime = (Instant) session.getAttribute(AuthSessions.AUTH_TIME);
            if (authTime == null || !Instant.now(clock).isBefore(authTime.plus(absoluteTimeout))) {
                audit.record("SESSION_ABSOLUTE_TIMEOUT", AuditOutcome.SUCCESS, Actor.of(user), "USER",
                        user.id().toString(), Map.of("hours", absoluteTimeout.toHours()));
                session.invalidate();
                SecurityContextHolder.clearContext(); // the request carries on as anonymous and gets a 401
            } else {
                response.setHeader(EXPIRES_HEADER, DateTimeFormatter.ISO_INSTANT.format(idleExpiry(session)));
            }
        }
        chain.doFilter(request, response);
    }

    /** The sliding idle window: it restarts at every request, it is not added to. */
    public static Instant idleExpiry(HttpSession session) {
        return Instant.ofEpochMilli(session.getLastAccessedTime()).plusSeconds(session.getMaxInactiveInterval());
    }
}
