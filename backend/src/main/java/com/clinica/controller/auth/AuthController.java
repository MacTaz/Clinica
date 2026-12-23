package com.clinica.controller.auth;

import com.clinica.dto.auth.ChangePasswordRequest;
import com.clinica.dto.auth.CodeRequest;
import com.clinica.dto.auth.LoginRequest;
import com.clinica.dto.auth.LoginResponse;
import com.clinica.dto.auth.MeResponse;
import com.clinica.dto.auth.MfaSetupResponse;
import com.clinica.exception.AuthFailedException;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.User;
import com.clinica.security.ApiErrorHandlers;
import com.clinica.security.AuthSessions;
import com.clinica.security.SessionTimeoutFilter;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import com.clinica.service.auth.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.format.DateTimeFormatter;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Thin HTTP adapter for sign-in (docs/SECURITY_SPEC.md 5.3): password, then change-password and TOTP enrollment
 * when due, then TOTP verification. Rules live in AuthService, session mechanics in AuthSessions.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final AuthSessions sessions;
    private final AuditService audit;

    public AuthController(AuthService authService, AuthSessions sessions, AuditService audit) {
        this.authService = authService;
        this.sessions = sessions;
        this.audit = audit;
    }

    /** Touching the token makes Spring set the XSRF-TOKEN cookie the frontend echoes back. */
    @GetMapping("/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void csrf(CsrfToken token) {
        token.getToken();
    }

    @PostMapping("/login")
    public LoginResponse login(@Valid @RequestBody LoginRequest body, HttpServletRequest request) {
        User user = authService.checkPassword(body.username().trim(), body.password());
        sessions.startPreAuth(request, user.getId());
        return new LoginResponse(AuthService.nextStep(user).name());
    }

    @PostMapping("/change-password")
    public LoginResponse changePassword(@Valid @RequestBody ChangePasswordRequest body, HttpServletRequest request,
                                        HttpServletResponse response) {
        boolean signedIn = sessions.isAuthenticated();
        Long userId = requireUser(request);
        AuthService.Step next = guarded(request, response,
                () -> authService.changePassword(userId, body.currentPassword(), body.newPassword()));
        return new LoginResponse(signedIn ? null : next.name());
    }

    @GetMapping("/mfa/setup")
    public MfaSetupResponse mfaSetup(HttpServletRequest request) {
        AuthService.MfaSetup setup = authService.beginMfaEnrollment(requirePreAuth(request));
        return new MfaSetupResponse(setup.secret(), setup.otpauthUri());
    }

    @PostMapping("/mfa/enable")
    public LoginResponse mfaEnable(@Valid @RequestBody CodeRequest body, HttpServletRequest request,
                                   HttpServletResponse response) {
        Long userId = requirePreAuth(request);
        return new LoginResponse(guarded(request, response, () -> authService.enableMfa(userId, body.code())).name());
    }

    @PostMapping("/mfa/verify")
    public MeResponse mfaVerify(@Valid @RequestBody CodeRequest body, HttpServletRequest request,
                                HttpServletResponse response) {
        Long userId = requirePreAuth(request);
        AuthService.Verified verified = guarded(request, response, () -> authService.verifyMfa(userId, body.code()));
        sessions.complete(request, response, verified.user(), verified.previousLoginAt());
        MeResponse me = sessions.profile(request);
        response.setHeader(SessionTimeoutFilter.EXPIRES_HEADER, DateTimeFormatter.ISO_INSTANT.format(me.sessionExpiresAt()));
        return me;
    }

    @GetMapping("/me")
    public MeResponse me(HttpServletRequest request) {
        return sessions.profile(request);
    }

    /** The request itself restarts the idle window; the filter reports the new expiry in the response header. */
    @PostMapping("/keepalive")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void keepAlive() {
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletRequest request, HttpServletResponse response) {
        audit.record("AUTH_LOGOUT", AuditOutcome.SUCCESS, Actor.current(), null, null, null);
        sessions.end(request, response);
    }

    private Long requireUser(HttpServletRequest request) {
        Long id = sessions.currentUserId(request);
        if (id == null) {
            throw new AuthFailedException(ApiErrorHandlers.UNAUTHENTICATED);
        }
        return id;
    }

    private Long requirePreAuth(HttpServletRequest request) {
        Long id = sessions.preAuthUserId(request);
        if (id == null) {
            throw new AuthFailedException(ApiErrorHandlers.UNAUTHENTICATED);
        }
        return id;
    }

    /** Drops the half-finished sign-in when a failure just locked the account. */
    private <T> T guarded(HttpServletRequest request, HttpServletResponse response, Supplier<T> action) {
        try {
            return action.get();
        } catch (AuthFailedException e) {
            if (e.endsFlow()) {
                sessions.end(request, response);
            }
            throw e;
        }
    }
}
