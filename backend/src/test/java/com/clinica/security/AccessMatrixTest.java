package com.clinica.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.support.IntegrationTestBase;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * docs/SECURITY_SPEC.md 12, test 1: every endpoint x every role plus anonymous. The endpoint list is read from the
 * controllers' own mappings, so a new endpoint with no expectation below fails the build instead of going untested.
 * Allowed means "not stopped by authentication or authorization" (a 400 for the empty body is fine); denied means
 * exactly 403, and anonymous callers of a protected endpoint get 401.
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccessMatrixTest extends IntegrationTestBase {

    enum Persona { ANONYMOUS, ADMIN, RECEPTIONIST, DOCTOR }

    private enum Kind { PUBLIC, AUTHENTICATED, ROLES }

    private record Access(Kind kind, Set<Role> roles) {
        static Access publicEndpoint() { return new Access(Kind.PUBLIC, Set.of()); }
        static Access anyUser() { return new Access(Kind.AUTHENTICATED, Set.of()); }
        static Access only(Role first, Role... more) { return new Access(Kind.ROLES, EnumSet.of(first, more)); }
    }

    private static final Access ADMIN_ONLY = Access.only(Role.ADMIN);
    private static final Access FRONT_DESK = Access.only(Role.RECEPTIONIST);
    private static final Access DOCTOR_ONLY = Access.only(Role.DOCTOR);
    private static final Access FRONT_DESK_OR_DOCTOR = Access.only(Role.RECEPTIONIST, Role.DOCTOR);

    /** docs/SECURITY_SPEC.md 4, one row per endpoint. */
    private static final Map<String, Access> EXPECTED = new LinkedHashMap<>();

    static {
        EXPECTED.put("GET /api/auth/csrf", Access.publicEndpoint());
        EXPECTED.put("POST /api/auth/login", Access.publicEndpoint());
        EXPECTED.put("POST /api/auth/change-password", Access.publicEndpoint()); // pre-auth state checked in the service
        EXPECTED.put("GET /api/auth/mfa/setup", Access.publicEndpoint());
        EXPECTED.put("POST /api/auth/mfa/enable", Access.publicEndpoint());
        EXPECTED.put("POST /api/auth/mfa/verify", Access.publicEndpoint());
        EXPECTED.put("GET /api/auth/me", Access.anyUser());
        EXPECTED.put("POST /api/auth/keepalive", Access.anyUser());
        EXPECTED.put("POST /api/auth/logout", Access.anyUser());

        EXPECTED.put("GET /api/admin/users", ADMIN_ONLY);
        EXPECTED.put("POST /api/admin/users", ADMIN_ONLY);
        EXPECTED.put("PUT /api/admin/users/{id}", ADMIN_ONLY);
        for (String action : List.of("disable", "enable", "unlock", "reset-password", "reset-mfa")) {
            EXPECTED.put("POST /api/admin/users/{id}/" + action, ADMIN_ONLY);
        }
        EXPECTED.put("GET /api/admin/doctor-options", ADMIN_ONLY);
        EXPECTED.put("GET /api/admin/audit-logs", ADMIN_ONLY);
        EXPECTED.put("GET /api/admin/audit-logs/verify", ADMIN_ONLY);

        EXPECTED.put("GET /api/patients", FRONT_DESK_OR_DOCTOR);
        EXPECTED.put("GET /api/patients/{id}", FRONT_DESK_OR_DOCTOR);
        EXPECTED.put("POST /api/patients", FRONT_DESK);
        EXPECTED.put("PUT /api/patients/{id}", FRONT_DESK);
        EXPECTED.put("PATCH /api/patients/{id}/archive", FRONT_DESK);
        EXPECTED.put("PATCH /api/patients/{id}/restore", FRONT_DESK);
        EXPECTED.put("POST /api/patients/{id}/history", DOCTOR_ONLY);
        EXPECTED.put("PUT /api/patients/{id}/medical-background", DOCTOR_ONLY);

        EXPECTED.put("GET /api/doctors", FRONT_DESK_OR_DOCTOR);
        EXPECTED.put("POST /api/doctors", FRONT_DESK);
        EXPECTED.put("PUT /api/doctors/{id}", FRONT_DESK);
        EXPECTED.put("DELETE /api/doctors/{id}", FRONT_DESK);

        EXPECTED.put("GET /api/appointments", FRONT_DESK_OR_DOCTOR);
        EXPECTED.put("GET /api/appointments/availability", FRONT_DESK);
        EXPECTED.put("POST /api/appointments", FRONT_DESK);
        EXPECTED.put("PATCH /api/appointments/{id}/complete", FRONT_DESK_OR_DOCTOR);
        EXPECTED.put("DELETE /api/appointments/{id}", FRONT_DESK);
        EXPECTED.put("POST /api/appointments/{id}/payment", FRONT_DESK);
        EXPECTED.put("GET /api/payments", FRONT_DESK);
    }

    private static final AtomicInteger RUN = new AtomicInteger();
    private static final AtomicInteger PASSED = new AtomicInteger();

    private record Endpoint(HttpMethod method, String pattern) {
        String key() { return method + " " + pattern; }
    }

    private List<Endpoint> mappedEndpoints() {
        RequestMappingHandlerMapping mappings = context.getBean("requestMappingHandlerMapping", RequestMappingHandlerMapping.class);
        List<Endpoint> found = new ArrayList<>();
        for (RequestMappingInfo info : mappings.getHandlerMethods().keySet()) {
            if (info.getPathPatternsCondition() == null) continue;
            for (String pattern : info.getPathPatternsCondition().getPatternValues()) {
                if (!pattern.startsWith("/api/")) continue;
                for (RequestMethod method : info.getMethodsCondition().getMethods()) {
                    found.add(new Endpoint(HttpMethod.valueOf(method.name()), pattern));
                }
            }
        }
        return found;
    }

    Stream<Arguments> endpointsByPersona() {
        List<Arguments> cases = new ArrayList<>();
        for (Endpoint endpoint : mappedEndpoints()) {
            for (Persona persona : Persona.values()) {
                cases.add(Arguments.of(endpoint.key(), persona));
            }
        }
        return cases.stream();
    }

    @Test
    void everyMappedEndpointHasAnExpectation() {
        Set<String> mapped = new TreeSet<>();
        mappedEndpoints().forEach(e -> mapped.add(e.key()));
        assertThat(mapped).as("endpoints with no row in the access matrix").isSubsetOf(EXPECTED.keySet());
        assertThat(EXPECTED.keySet()).as("matrix rows for endpoints that no longer exist").isSubsetOf(mapped);
    }

    @ParameterizedTest(name = "{0} as {1}")
    @MethodSource("endpointsByPersona")
    void endpointHonoursTheMatrix(String key, Persona persona) throws Exception {
        RUN.incrementAndGet();
        Access access = EXPECTED.get(key);
        assertThat(access).as("a matrix row for " + key).isNotNull();
        String method = key.substring(0, key.indexOf(' '));
        String pattern = key.substring(key.indexOf(' ') + 1);

        int status = status(call(userFor(persona), HttpMethod.valueOf(method), concretePath(pattern), bodyFor(method)));

        boolean blocked = status == 401 || status == 403;
        switch (access.kind()) {
            // Open to everyone: only a 403 would be wrong. A 401 from the service itself ("no sign-in in progress") is correct.
            case PUBLIC -> assertThat(status).as("public endpoint answered " + status).isNotEqualTo(403);
            case AUTHENTICATED -> {
                if (persona == Persona.ANONYMOUS) assertThat(status).isEqualTo(401);
                else assertThat(blocked).as("signed-in user answered " + status).isFalse();
            }
            case ROLES -> {
                if (persona == Persona.ANONYMOUS) {
                    assertThat(status).isEqualTo(401);
                } else if (access.roles().contains(roleOf(persona))) {
                    assertThat(blocked).as("allowed role answered " + status).isFalse();
                } else {
                    assertThat(status).isEqualTo(403);
                }
            }
        }
        PASSED.incrementAndGet();
    }

    @ParameterizedTest(name = "unmapped path as {0}")
    @MethodSource("personas")
    void anythingNotListedIsDenied(Persona persona) throws Exception {
        int status = status(get(userFor(persona), "/api/not-a-real-endpoint"));
        assertThat(status).isEqualTo(persona == Persona.ANONYMOUS ? 401 : 403);
    }

    static Stream<Persona> personas() {
        return Stream.of(Persona.values());
    }

    @AfterAll
    static void report() {
        System.out.printf("ACCESS MATRIX: %d of %d cases passed (%.1f%%)%n", PASSED.get(), RUN.get(),
                RUN.get() == 0 ? 0.0 : 100.0 * PASSED.get() / RUN.get());
    }

    // ---- helpers -------------------------------------------------------------------------------------------

    private User userFor(Persona persona) {
        return switch (persona) {
            case ANONYMOUS -> null;
            case ADMIN -> admin;
            case RECEPTIONIST -> rita;
            case DOCTOR -> docA;
        };
    }

    private static Role roleOf(Persona persona) {
        return Role.valueOf(persona.name());
    }

    /** Real ids, so a doctor on their own appointment or linked patient is genuinely allowed. */
    private String concretePath(String pattern) {
        String path = pattern;
        if (path.startsWith("/api/patients/")) path = path.replace("{id}", String.valueOf(patient1.getId()));
        if (path.startsWith("/api/appointments/")) path = path.replace("{id}", String.valueOf(apptA1.getId()));
        if (path.startsWith("/api/doctors/")) path = path.replace("{id}", String.valueOf(doctorB.getId()));
        if (path.startsWith("/api/admin/users/")) path = path.replace("{id}", String.valueOf(rita.getId()));
        if (path.equals("/api/appointments/availability")) path += "?date=2031-01-04";
        return path;
    }

    private static String bodyFor(String method) {
        return method.equals("POST") || method.equals("PUT") || method.equals("PATCH") ? "{}" : null;
    }
}
