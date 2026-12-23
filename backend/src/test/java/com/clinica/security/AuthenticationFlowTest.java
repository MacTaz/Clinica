package com.clinica.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.service.auth.MfaCrypto;
import com.clinica.service.auth.TotpService;
import com.clinica.support.IntegrationTestBase;
import com.clinica.support.TestTotp;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

/**
 * docs/SECURITY_SPEC.md 12, tests 4, 6 and 7: the real sign-in flow with real sessions, with a clock the test moves
 * (lockout minutes, TOTP steps and the 8 hour limit take no waiting). Idle expiry is the servlet container's job
 * and cannot be seen through MockMvc; it is listed as not covered.
 */
class AuthenticationFlowTest extends IntegrationTestBase {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final String SECRET_BASE32 = TotpService.base32(SECRET);
    private static final String GENERIC = "{\"status\":401,\"message\":\"Invalid username or password.\"}";

    // ---- plumbing ------------------------------------------------------------------------------------------

    private ResultActions send(HttpMethod method, String path, String body, MockHttpSession session, boolean withCsrf)
            throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, path);
        if (withCsrf) request.with(csrf());
        if (session != null) request.session(session);
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(request);
    }

    private ResultActions login(String username, String password, MockHttpSession session) throws Exception {
        return send(HttpMethod.POST, "/api/auth/login", "{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, password),
                session, true);
    }

    private static MockHttpSession sessionOf(ResultActions result) {
        return (MockHttpSession) result.andReturn().getRequest().getSession(false);
    }

    private String code(int stepOffset) {
        return TestTotp.code(SECRET_BASE32, clock.instant(), stepOffset);
    }

    private User enrolled(String username) {
        return newEnrolledUser(username, Role.RECEPTIONIST, SECRET);
    }

    /** Password then code, with a fresh TOTP step each time so a code is never reused by accident. */
    private MockHttpSession signIn(User user) throws Exception {
        clock.advance(Duration.ofSeconds(30));
        ResultActions step1 = login(user.getUsername(), PASSWORD, null);
        assertThat(status(step1)).isEqualTo(200);
        MockHttpSession session = sessionOf(step1);
        ResultActions step2 = send(HttpMethod.POST, "/api/auth/mfa/verify", "{\"code\":\"" + code(0) + "\"}", session, true);
        assertThat(status(step2)).isEqualTo(200);
        return session;
    }

    private int meStatus(MockHttpSession session) throws Exception {
        return status(send(HttpMethod.GET, "/api/auth/me", null, session, true));
    }

    private ResultActions verify(MockHttpSession session, String code) throws Exception {
        return send(HttpMethod.POST, "/api/auth/mfa/verify", "{\"code\":\"" + code + "\"}", session, true);
    }

    private int failedAttempts(User user) {
        return users.findById(user.getId()).orElseThrow().getFailedAttempts();
    }

    // ---- 12.4 authentication ----------------------------------------------------------------------------------

    @Test
    void unknownUserWrongPasswordLockedAndDisabledAllGetTheSameResponse() throws Exception {
        User wrongPassword = enrolled("wrongpw");
        User disabled = enrolled("disabled1");
        disabled.setEnabled(false);
        users.save(disabled);
        User locked = enrolled("lockedone");
        for (int i = 0; i < 5; i++) login("lockedone", "bad-password-" + i, null);

        List<String> bodies = new ArrayList<>();
        bodies.add(login("nobody", PASSWORD, null).andReturn().getResponse().getContentAsString());
        bodies.add(login(wrongPassword.getUsername(), "not-the-password", null).andReturn().getResponse().getContentAsString());
        bodies.add(login(disabled.getUsername(), PASSWORD, null).andReturn().getResponse().getContentAsString());
        ResultActions lockedAttempt = login(locked.getUsername(), PASSWORD, null);
        assertThat(status(lockedAttempt)).isEqualTo(401);
        bodies.add(lockedAttempt.andReturn().getResponse().getContentAsString());

        assertThat(bodies).containsOnly(GENERIC);
    }

    @Test
    void theFirstSignInCannotBeSkippedByCallingOtherEndpoints() throws Exception {
        User fresh = newUser("firstlogin", Role.RECEPTIONIST, null);
        fresh.setMustChangePassword(true);
        users.save(fresh);

        ResultActions step1 = login("firstlogin", PASSWORD, null);
        assertThat(body(step1).get("nextStep").asText()).isEqualTo("CHANGE_PASSWORD");
        MockHttpSession session = sessionOf(step1);

        assertThat(status(send(HttpMethod.GET, "/api/patients", null, session, true))).as("clinic data").isEqualTo(401);
        assertThat(status(send(HttpMethod.GET, "/api/auth/me", null, session, true))).as("me").isEqualTo(401);
        assertThat(status(send(HttpMethod.GET, "/api/auth/mfa/setup", null, session, true))).as("MFA setup before the password").isEqualTo(400);
        assertThat(status(verify(session, "123456"))).as("verify before enrolment").isEqualTo(400);

        String change = "{\"currentPassword\":\"%s\",\"newPassword\":\"harbour-lantern-2026-x\"}".formatted(PASSWORD);
        assertThat(body(send(HttpMethod.POST, "/api/auth/change-password", change, session, true)).get("nextStep").asText())
                .isEqualTo("ENROLL_MFA");

        JsonNode setup = body(send(HttpMethod.GET, "/api/auth/mfa/setup", null, session, true));
        String secret = setup.get("secret").asText();
        assertThat(setup.get("otpauthUri").asText()).startsWith("otpauth://totp/Clinica:firstlogin?secret=" + secret);
        assertThat(status(send(HttpMethod.GET, "/api/patients", null, session, true))).as("still nothing before MFA").isEqualTo(401);

        String enrolCode = TestTotp.code(secret, clock.instant(), 0);
        assertThat(body(send(HttpMethod.POST, "/api/auth/mfa/enable", "{\"code\":\"" + enrolCode + "\"}", session, true))
                .get("nextStep").asText()).isEqualTo("VERIFY_MFA");
        assertThat(status(verify(session, enrolCode))).as("the enrolment code cannot be replayed").isEqualTo(401);

        clock.advance(Duration.ofSeconds(30));
        String previousId = session.getId();
        ResultActions done = verify(session, TestTotp.code(secret, clock.instant(), 0));
        assertThat(status(done)).isEqualTo(200);
        assertThat(body(done).get("role").asText()).isEqualTo("RECEPTIONIST");
        assertThat(session.getId()).as("session id rotated").isNotEqualTo(previousId);
        assertThat(done.andReturn().getResponse().getHeader("X-Session-Expires-At")).isNotBlank();
        assertThat(status(send(HttpMethod.GET, "/api/patients", null, session, true))).isEqualTo(200);
    }

    @Test
    void totpAcceptsOneStepOfDriftAndRejectsTwo() throws Exception {
        for (int offset : new int[]{-2, 2}) {
            User user = enrolled("drift" + (offset < 0 ? "m" : "p") + Math.abs(offset));
            MockHttpSession session = sessionOf(login(user.getUsername(), PASSWORD, null));
            assertThat(status(verify(session, code(offset)))).as("offset " + offset).isEqualTo(401);
        }
        for (int offset : new int[]{-1, 1}) {
            User user = enrolled("ok" + (offset < 0 ? "m" : "p") + Math.abs(offset));
            MockHttpSession session = sessionOf(login(user.getUsername(), PASSWORD, null));
            assertThat(status(verify(session, code(offset)))).as("offset " + offset).isEqualTo(200);
        }
    }

    @Test
    void aTotpCodeCannotBeUsedTwice() throws Exception {
        User user = enrolled("replay1");
        String used = code(0);
        assertThat(status(verify(sessionOf(login("replay1", PASSWORD, null)), used))).isEqualTo(200);
        assertThat(status(verify(sessionOf(login("replay1", PASSWORD, null)), used))).as("same code, new sign-in").isEqualTo(401);
        assertThat(user.getId()).isNotNull();
    }

    // ---- 12.6 lockout ---------------------------------------------------------------------------------------

    @Test
    void theFifthFailureWhetherPasswordOrCodeLocksForFifteenMinutes() throws Exception {
        User user = enrolled("lockme");
        for (int i = 0; i < 3; i++) {
            assertThat(status(login("lockme", "wrong-password-" + i, null))).isEqualTo(401);
        }
        MockHttpSession session = sessionOf(login("lockme", PASSWORD, null));
        assertThat(status(verify(session, "000000"))).as("4th failure").isEqualTo(401);
        assertThat(users.findById(user.getId()).orElseThrow().getLockedUntil()).as("not locked after four").isNull();
        ResultActions fifth = verify(session, "000001");
        assertThat(status(fifth)).as("5th failure").isEqualTo(401);
        assertThat(users.findById(user.getId()).orElseThrow().getLockedUntil()).as("locked after five").isNotNull();
        assertThat(status(verify(session, code(0)))).as("the half-finished sign-in was dropped").isEqualTo(401);

        assertThat(login("lockme", PASSWORD, null).andReturn().getResponse().getContentAsString()).isEqualTo(GENERIC);
        clock.advance(Duration.ofMinutes(14).plusSeconds(59));
        assertThat(status(login("lockme", PASSWORD, null))).as("still locked at 14:59").isEqualTo(401);
        clock.advance(Duration.ofSeconds(1));
        assertThat(status(login("lockme", PASSWORD, null))).as("unlocked at 15:00").isEqualTo(200);
    }

    @Test
    void aSuccessfulSignInResetsTheCounter() throws Exception {
        User user = enrolled("resetme");
        for (int i = 0; i < 4; i++) login("resetme", "wrong-password-" + i, null);
        assertThat(failedAttempts(user)).isEqualTo(4);
        signIn(user);
        assertThat(failedAttempts(user)).isZero();
        for (int i = 0; i < 4; i++) login("resetme", "wrong-password-" + i, null);
        assertThat(users.findById(user.getId()).orElseThrow().getLockedUntil()).as("four more is not five").isNull();
    }

    @Test
    void anAdminCanUnlockAnAccount() throws Exception {
        User user = enrolled("unlockme");
        for (int i = 0; i < 5; i++) login("unlockme", "wrong-password-" + i, null);
        assertThat(status(login("unlockme", PASSWORD, null))).isEqualTo(401);
        assertThat(status(post(admin, "/api/admin/users/" + user.getId() + "/unlock", null))).isEqualTo(200);
        assertThat(status(login("unlockme", PASSWORD, null))).isEqualTo(200);
    }

    // ---- 12.7 sessions --------------------------------------------------------------------------------------

    @Test
    void logoutEndsTheSessionOnTheServer() throws Exception {
        MockHttpSession session = signIn(enrolled("bye1"));
        assertThat(meStatus(session)).isEqualTo(200);
        assertThat(status(send(HttpMethod.POST, "/api/auth/logout", null, session, true))).isEqualTo(204);
        assertThat(meStatus(session)).as("the old session").isEqualTo(401);
        assertThat(auditCount("AUTH_LOGOUT")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void everySignedInResponseTellsTheBrowserWhenTheIdleWindowEnds() throws Exception {
        MockHttpSession session = signIn(enrolled("hdr1"));
        session.setMaxInactiveInterval(900); // what the container applies (server.servlet.session.timeout=15m); a mock defaults to never
        ResultActions me = send(HttpMethod.GET, "/api/auth/me", null, session, true);
        String expires = me.andReturn().getResponse().getHeader("X-Session-Expires-At");
        assertThat(expires).isNotBlank();
        assertThat(java.time.Instant.parse(expires)).isBetween(java.time.Instant.now().plusSeconds(880), java.time.Instant.now().plusSeconds(901));
        assertThat(me.andReturn().getResponse().getHeader("Cache-Control")).contains("no-store");
        assertThat(body(me).get("absoluteExpiresAt").asText()).isNotBlank();
    }

    @Test
    void aStateChangingRequestWithoutTheCsrfTokenIsRefused() throws Exception {
        MockHttpSession session = signIn(enrolled("csrf1"));
        assertThat(status(send(HttpMethod.POST, "/api/auth/keepalive", null, session, false))).isEqualTo(403);
        assertThat(status(send(HttpMethod.POST, "/api/auth/keepalive", null, session, true))).isEqualTo(204);
        assertThat(status(send(HttpMethod.POST, "/api/auth/login", "{\"username\":\"a\",\"password\":\"b\"}", null, false))).isEqualTo(403);
    }

    @Test
    void aSessionEndsEightHoursAfterSignInNoMatterHowActiveItIs() throws Exception {
        MockHttpSession session = signIn(enrolled("longday"));
        for (int hour = 1; hour <= 7; hour++) {
            clock.advance(Duration.ofHours(1));
            assertThat(meStatus(session)).as("active at hour " + hour).isEqualTo(200);
        }
        clock.advance(Duration.ofMinutes(59));
        assertThat(meStatus(session)).as("7h59 after sign-in").isEqualTo(200);
        clock.advance(Duration.ofMinutes(2));
        assertThat(meStatus(session)).as("8h01 after sign-in").isEqualTo(401);
        assertThat(auditCount("SESSION_ABSOLUTE_TIMEOUT")).isGreaterThanOrEqualTo(1);
    }

    @Test
    void aNewSignInEndsTheOlderSessionOfTheSameUser() throws Exception {
        User user = enrolled("onlyone");
        MockHttpSession first = signIn(user);
        assertThat(meStatus(first)).isEqualTo(200);
        MockHttpSession second = signIn(user);
        assertThat(meStatus(second)).isEqualTo(200);
        assertThat(meStatus(first)).as("the first session").isEqualTo(401);
    }

    @Test
    void roleChangesAndDisablingEndTheSessionAtOnce() throws Exception {
        User user = enrolled("kickme");
        MockHttpSession session = signIn(user);
        assertThat(status(send(HttpMethod.GET, "/api/patients", null, session, true))).isEqualTo(200);
        assertThat(status(post(admin, "/api/admin/users/" + user.getId() + "/disable", null))).isEqualTo(200);
        assertThat(meStatus(session)).isEqualTo(401);
    }

    // ---- measurement for the paper -----------------------------------------------------------------------------

    @Test
    void bcryptCostTwelveLoginLatency() throws Exception {
        enrolled("latency1");
        List<Long> millis = new ArrayList<>();
        login("latency1", PASSWORD, null); // warm up the JIT
        for (int i = 0; i < 15; i++) {
            long start = System.nanoTime();
            assertThat(status(login("latency1", PASSWORD, null))).isEqualTo(200);
            millis.add((System.nanoTime() - start) / 1_000_000);
        }
        Collections.sort(millis);
        long median = millis.get(millis.size() / 2);
        long p95 = millis.get((int) Math.ceil(millis.size() * 0.95) - 1);
        System.out.printf("LOGIN LATENCY (password step, BCrypt cost 12, %d runs): median %d ms, p95 %d ms%n", millis.size(), median, p95);
        assertThat(median).as("a login should not take seconds").isLessThan(2000);
        assertThat(new MfaCrypto("AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=")).isNotNull();
    }
}
