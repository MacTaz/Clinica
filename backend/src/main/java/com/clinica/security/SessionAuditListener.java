package com.clinica.security;

import com.clinica.model.audit.AuditOutcome;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpSessionEvent;
import jakarta.servlet.http.HttpSessionListener;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Records SESSION_IDLE_TIMEOUT when the container expires a signed-in session that was left idle. */
@Component
public class SessionAuditListener implements HttpSessionListener {

    private final AuditService audit;

    public SessionAuditListener(AuditService audit) {
        this.audit = audit;
    }

    @Override
    public void sessionDestroyed(HttpSessionEvent event) {
        HttpSession session = event.getSession();
        Long userId = (Long) session.getAttribute(AuthSessions.AUDIT_USER_ID);
        if (userId == null) {
            return; // never completed sign-in
        }
        long idleMillis = System.currentTimeMillis() - session.getLastAccessedTime();
        if (idleMillis < session.getMaxInactiveInterval() * 1000L) {
            return; // ended by logout, absolute timeout or a newer sign-in, which audit themselves
        }
        audit.record("SESSION_IDLE_TIMEOUT", AuditOutcome.SUCCESS,
                new Actor(userId, (String) session.getAttribute(AuthSessions.AUDIT_USERNAME),
                        (String) session.getAttribute(AuthSessions.AUDIT_ROLE)),
                "USER", userId.toString(), Map.of("minutes", session.getMaxInactiveInterval() / 60),
                null, session.getId());
    }
}
