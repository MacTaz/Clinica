package com.clinica.security;

import com.clinica.model.user.User;
import com.clinica.dto.auth.MeResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.session.SessionAuthenticationStrategy;
import org.springframework.security.web.context.SecurityContextRepository;
import org.springframework.stereotype.Component;

/**
 * The session life cycle of a sign-in (docs/SECURITY_SPEC.md 5.3 and 6). A correct password opens a pre-auth
 * session that holds only a user id and grants no authority; the role is granted at the end of MFA verification,
 * on a rotated session id.
 */
@Component
public class AuthSessions {

    static final String PRE_AUTH_USER = "clinica.preAuthUserId";
    public static final String AUTH_TIME = "clinica.authTime";
    static final String PREVIOUS_LOGIN = "clinica.previousLoginAt";
    static final String AUDIT_USER_ID = "clinica.userId";
    static final String AUDIT_USERNAME = "clinica.username";
    static final String AUDIT_ROLE = "clinica.role";

    private final SessionAuthenticationStrategy strategy;
    private final SecurityContextRepository contextRepository;
    private final Clock clock;
    private final Duration absoluteTimeout;

    public AuthSessions(SessionAuthenticationStrategy strategy, SecurityContextRepository contextRepository, Clock clock,
                        @Value("${clinica.session.absolute-timeout}") Duration absoluteTimeout) {
        this.strategy = strategy;
        this.contextRepository = contextRepository;
        this.clock = clock;
        this.absoluteTimeout = absoluteTimeout;
    }

    public Duration absoluteTimeout() {
        return absoluteTimeout;
    }

    /** Starts a fresh pre-auth session, dropping whatever session this browser had. */
    public void startPreAuth(HttpServletRequest request, Long userId) {
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate();
        }
        request.getSession(true).setAttribute(PRE_AUTH_USER, userId);
    }

    public Long preAuthUserId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        return session == null ? null : (Long) session.getAttribute(PRE_AUTH_USER);
    }

    /** The signed-in user, or the one part-way through signing in. */
    public Long currentUserId(HttpServletRequest request) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AuthUser user) {
            return user.id();
        }
        return preAuthUserId(request);
    }

    public boolean isAuthenticated() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        return auth != null && auth.getPrincipal() instanceof AuthUser;
    }

    /** Grants the role: rotates the session id, enforces one session per user, stores the security context. */
    public void complete(HttpServletRequest request, HttpServletResponse response, User user, Instant previousLogin) {
        HttpSession session = request.getSession(false);
        session.removeAttribute(PRE_AUTH_USER);

        Authentication auth = UsernamePasswordAuthenticationToken.authenticated(AuthUser.of(user), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name())));
        strategy.onAuthentication(auth, request, response); // new session id, expires this user's older session

        SecurityContext context = SecurityContextHolder.getContextHolderStrategy().createEmptyContext();
        context.setAuthentication(auth);
        SecurityContextHolder.getContextHolderStrategy().setContext(context);
        contextRepository.saveContext(context, request, response);

        session = request.getSession(false);
        session.setAttribute(AUTH_TIME, Instant.now(clock).truncatedTo(ChronoUnit.MILLIS));
        session.setAttribute(AUDIT_USER_ID, user.getId());
        session.setAttribute(AUDIT_USERNAME, user.getUsername());
        session.setAttribute(AUDIT_ROLE, user.getRole().name());
        if (previousLogin != null) {
            session.setAttribute(PREVIOUS_LOGIN, previousLogin);
        }
    }

    /** Ends the session server-side and clears the cookie. */
    public void end(HttpServletRequest request, HttpServletResponse response) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from("JSESSIONID", "")
                .path("/").httpOnly(true).sameSite("Strict").maxAge(0).build().toString());
    }

    public MeResponse profile(HttpServletRequest request) {
        AuthUser user = (AuthUser) SecurityContextHolder.getContext().getAuthentication().getPrincipal();
        HttpSession session = request.getSession(false);
        Instant previous = (Instant) session.getAttribute(PREVIOUS_LOGIN);
        Instant authTime = (Instant) session.getAttribute(AUTH_TIME);
        return new MeResponse(user.username(), user.fullName(), user.role().name(), user.doctorId(), previous,
                SessionTimeoutFilter.idleExpiry(session), authTime == null ? null : authTime.plus(absoluteTimeout));
    }
}
