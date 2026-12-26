package com.clinica.security;

import com.clinica.exception.ApiError;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** 401 and 403 in the existing ApiError shape, each audited (docs/SECURITY_SPEC.md 8.3). */
@Component
public class ApiErrorHandlers implements AuthenticationEntryPoint, AccessDeniedHandler {

    public static final String UNAUTHENTICATED = "Authentication required.";
    public static final String FORBIDDEN = "You do not have permission to perform this action.";

    private final AuditService audit;
    private final JsonMapper json;

    public ApiErrorHandlers(AuditService audit, JsonMapper json) {
        this.audit = audit;
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        // The page-load probe of /auth/me is expected to 401 when nobody is signed in; auditing it would only add noise.
        if (!"/api/auth/me".equals(request.getRequestURI())) {
            audit.record("UNAUTHENTICATED_REQUEST", AuditOutcome.DENIED, Actor.ANONYMOUS, null, null,
                    Map.of("method", request.getMethod(), "path", request.getRequestURI()));
        }
        write(response, 401, UNAUTHENTICATED);
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException {
        audit.record("ACCESS_DENIED", AuditOutcome.DENIED, Actor.current(), null, null,
                Map.of("method", request.getMethod(), "path", request.getRequestURI()));
        write(response, 403, FORBIDDEN);
    }

    public void write(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(json.writeValueAsString(new ApiError(status, message)));
    }
}
