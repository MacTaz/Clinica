package com.clinica.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.support.IntegrationTestBase;
import com.clinica.support.TestTotp;
import com.clinica.service.auth.TotpService;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/**
 * docs/SECURITY_SPEC.md 12, test 8: for each action in the event catalog, one real request writes exactly the
 * expected audit rows, with the right actor, target and outcome. Prints the completeness percentage.
 * (SESSION_IDLE_TIMEOUT is raised by the servlet container and is not reachable through MockMvc.)
 */
class AuditCompletenessTest extends IntegrationTestBase {

    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final String SECRET_BASE32 = TotpService.base32(SECRET);

    /** action|outcome|actor|targetType|targetId, with * where the id is only known after the call. */
    private static String row(String action, String outcome, String actor, String targetType, Object targetId) {
        return String.join("|", action, outcome, actor == null ? "-" : actor, targetType == null ? "-" : targetType,
                targetId == null ? "-" : String.valueOf(targetId));
    }

    private interface Step {
        void run() throws Exception;
    }

    private final List<String> problems = new ArrayList<>();
    private int scenarios;

    private void expect(String name, Step step, String... expectedRows) throws Exception {
        scenarios++;
        long before = lastAuditId();
        step.run();
        List<String> actual = new ArrayList<>();
        for (Map<String, Object> r : jdbc.queryForList(
                "SELECT action, outcome, actor_username, target_type, target_id FROM audit_log WHERE id > ? ORDER BY id", before)) {
            actual.add(row((String) r.get("action"), (String) r.get("outcome"), (String) r.get("actor_username"),
                    (String) r.get("target_type"), r.get("target_id")));
        }
        List<String> expected = List.of(expectedRows);
        boolean same = expected.size() == actual.size();
        for (int i = 0; same && i < expected.size(); i++) {
            String e = expected.get(i);
            String a = actual.get(i);
            same = e.endsWith("|*") ? a.startsWith(e.substring(0, e.length() - 1)) && !a.endsWith("|-") : e.equals(a);
        }
        if (!same) {
            problems.add(name + ": expected " + expected + " but the log got " + actual);
        }
    }

    private User enrolled(String name) {
        return newEnrolledUser(name, Role.RECEPTIONIST, SECRET);
    }

    private MockHttpSession passwordStep(String username) throws Exception {
        var result = mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"%s\",\"password\":\"%s\"}".formatted(username, PASSWORD)));
        return (MockHttpSession) result.andReturn().getRequest().getSession(false);
    }

    private void verifyCode(MockHttpSession session, String code) throws Exception {
        mvc.perform(MockMvcRequestBuilders.post("/api/auth/mfa/verify").with(csrf()).session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"" + code + "\"}"));
    }

    @Test
    void everyEventInTheCatalogIsRecordedExactlyOnce() throws Exception {
        User aud = enrolled("aud1");
        String audId = String.valueOf(aud.getId());
        String doc = docA.getUsername();

        // ---- authentication
        expect("login password ok", () -> passwordStep("aud1"), row("AUTH_LOGIN_PASSWORD_OK", "SUCCESS", "aud1", "USER", audId));
        expect("login wrong password", () -> mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"aud1\",\"password\":\"wrong-password-1\"}")),
                row("AUTH_LOGIN_FAILED", "FAILURE", "aud1", "USER", audId));
        expect("login unknown user", () -> mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"nobody\",\"password\":\"wrong-password-1\"}")),
                row("AUTH_LOGIN_FAILED", "FAILURE", null, null, null));
        MockHttpSession[] session = new MockHttpSession[1];
        session[0] = passwordStep("aud1");
        expect("wrong code", () -> verifyCode(session[0], "000000"), row("AUTH_MFA_FAILED", "FAILURE", "aud1", "USER", audId));
        clock.advance(Duration.ofSeconds(30));
        expect("right code", () -> verifyCode(session[0], TestTotp.code(SECRET_BASE32, clock.instant(), 0)),
                row("AUTH_MFA_OK", "SUCCESS", "aud1", "USER", audId));
        expect("logout", () -> mvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").with(csrf()).session(session[0])),
                row("AUTH_LOGOUT", "SUCCESS", "aud1", null, null));

        User victim = enrolled("lock1");
        String victimId = String.valueOf(victim.getId());
        for (int i = 0; i < 4; i++) {
            mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"lock1\",\"password\":\"wrong-password-" + i + "\"}"));
        }
        expect("fifth failure locks", () -> mvc.perform(MockMvcRequestBuilders.post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"lock1\",\"password\":\"wrong-password-9\"}")),
                row("AUTH_LOGIN_FAILED", "FAILURE", "lock1", "USER", victimId), row("ACCOUNT_LOCKED", "SUCCESS", "lock1", "USER", victimId));
        expect("admin unlock", () -> post(admin, "/api/admin/users/" + victimId + "/unlock", null),
                row("ACCOUNT_UNLOCKED", "SUCCESS", "admin1", "USER", victimId));

        User first = newUser("first1", Role.RECEPTIONIST, null);
        first.setMustChangePassword(true);
        users.save(first);
        String firstId = String.valueOf(first.getId());
        MockHttpSession firstSession = passwordStep("first1");
        expect("password change", () -> mvc.perform(MockMvcRequestBuilders.post("/api/auth/change-password").with(csrf())
                        .session(firstSession).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"currentPassword\":\"%s\",\"newPassword\":\"harbour-lantern-2026-x\"}".formatted(PASSWORD))),
                row("PASSWORD_CHANGED", "SUCCESS", "first1", "USER", firstId));
        JsonNode setup = json.readTree(mvc.perform(MockMvcRequestBuilders.get("/api/auth/mfa/setup").session(firstSession))
                .andReturn().getResponse().getContentAsString());
        expect("mfa enrolment", () -> mvc.perform(MockMvcRequestBuilders.post("/api/auth/mfa/enable").with(csrf()).session(firstSession)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + TestTotp.code(setup.get("secret").asText(), clock.instant(), 0) + "\"}")),
                row("MFA_ENROLLED", "SUCCESS", "first1", "USER", firstId));

        // ---- refusals
        expect("access denied", () -> get(docA, "/api/payments"), row("ACCESS_DENIED", "DENIED", doc, null, null));
        expect("unauthenticated", () -> get(null, "/api/patients"), row("UNAUTHENTICATED_REQUEST", "DENIED", null, null, null));

        // ---- administration
        expect("user created", () -> post(admin, "/api/admin/users",
                "{\"username\":\"newbie\",\"fullName\":\"New Bie\",\"role\":\"RECEPTIONIST\"}"),
                row("USER_CREATED", "SUCCESS", "admin1", "USER", "*"));
        String ritaId = String.valueOf(rita.getId());
        expect("user renamed", () -> call(admin, HttpMethod.PUT, "/api/admin/users/" + ritaId,
                "{\"fullName\":\"Rita R.\",\"role\":\"RECEPTIONIST\"}"), row("USER_UPDATED", "SUCCESS", "admin1", "USER", ritaId));
        User mover = newUser("mover1", Role.RECEPTIONIST, null);
        String moverId = String.valueOf(mover.getId());
        expect("role and link changed", () -> call(admin, HttpMethod.PUT, "/api/admin/users/" + moverId,
                        "{\"fullName\":\"mover1 Fixture\",\"role\":\"DOCTOR\",\"doctorId\":" + newDoctor("Dr. Mover", "09175550000").getId() + "}"),
                row("ROLE_CHANGED", "SUCCESS", "admin1", "USER", moverId), row("DOCTOR_LINK_CHANGED", "SUCCESS", "admin1", "USER", moverId));
        expect("user disabled", () -> post(admin, "/api/admin/users/" + moverId + "/disable", null),
                row("USER_DISABLED", "SUCCESS", "admin1", "USER", moverId));
        expect("user enabled", () -> post(admin, "/api/admin/users/" + moverId + "/enable", null),
                row("USER_ENABLED", "SUCCESS", "admin1", "USER", moverId));
        expect("password reset", () -> post(admin, "/api/admin/users/" + moverId + "/reset-password", null),
                row("PASSWORD_RESET_BY_ADMIN", "SUCCESS", "admin1", "USER", moverId));
        expect("mfa reset", () -> post(admin, "/api/admin/users/" + moverId + "/reset-mfa", null),
                row("MFA_RESET_BY_ADMIN", "SUCCESS", "admin1", "USER", moverId));
        expect("log viewed", () -> get(admin, "/api/admin/audit-logs?size=5"), row("AUDIT_LOG_VIEWED", "SUCCESS", "admin1", null, null));
        expect("chain verified", () -> get(admin, "/api/admin/audit-logs/verify"), row("AUDIT_CHAIN_VERIFIED", "SUCCESS", "admin1", null, null));

        // ---- patients
        String p1 = String.valueOf(patient1.getId());
        expect("patient created", () -> post(rita, "/api/patients", "{\"name\":\"New Patient\",\"age\":20,\"contact\":\"09191110000\"}"),
                row("PATIENT_CREATED", "SUCCESS", "rita", "PATIENT", "*"));
        expect("patient updated", () -> call(rita, HttpMethod.PUT, "/api/patients/" + p1,
                        "{\"name\":\"Pia Garcia\",\"age\":31,\"contact\":\"09180000001\",\"ailment\":\"cough\"}"),
                row("PATIENT_UPDATED", "SUCCESS", "rita", "PATIENT", p1));
        expect("patient archived", () -> call(rita, HttpMethod.PATCH, "/api/patients/" + patient3.getId() + "/archive", null),
                row("PATIENT_ARCHIVED", "SUCCESS", "rita", "PATIENT", patient3.getId()));
        expect("patient restored", () -> call(rita, HttpMethod.PATCH, "/api/patients/" + patient3.getId() + "/restore", null),
                row("PATIENT_RESTORED", "SUCCESS", "rita", "PATIENT", patient3.getId()));
        expect("patient list (front desk)", () -> get(rita, "/api/patients"), row("PATIENT_LIST_VIEWED", "SUCCESS", "rita", null, null));
        expect("patient list (doctor)", () -> get(docA, "/api/patients"), row("PATIENT_LIST_VIEWED", "SUCCESS", doc, null, null));
        expect("patient record", () -> get(docA, "/api/patients/" + p1), row("PATIENT_RECORD_VIEWED", "SUCCESS", doc, "PATIENT", p1));
        expect("history appended", () -> post(docA, "/api/patients/" + p1 + "/history", "{\"entry\":\"note\"}"),
                row("MEDICAL_HISTORY_APPENDED", "SUCCESS", doc, "PATIENT", p1));
        expect("background set", () -> call(docA, HttpMethod.PUT, "/api/patients/" + p1 + "/medical-background", "{\"background\":\"b\"}"),
                row("MEDICAL_BACKGROUND_SET", "SUCCESS", doc, "PATIENT", p1));

        // ---- doctors
        String dA = String.valueOf(doctorA.getId());
        String week = "[" + String.join(",", java.util.Arrays.stream(java.time.DayOfWeek.values())
                .map(d -> "{\"dayOfWeek\":\"%s\",\"startTime\":\"08:00\",\"endTime\":\"17:00\"}".formatted(d)).toList()) + "]";
        expect("doctor list", () -> get(rita, "/api/doctors"), row("DOCTOR_LIST_VIEWED", "SUCCESS", "rita", null, null));
        expect("doctor created", () -> post(rita, "/api/doctors",
                        "{\"name\":\"Dr. Fresh\",\"age\":35,\"contact\":\"09176660000\",\"schedules\":" + week + "}"),
                row("DOCTOR_CREATED", "SUCCESS", "rita", "DOCTOR", "*"));
        expect("doctor updated", () -> call(rita, HttpMethod.PUT, "/api/doctors/" + dA,
                        "{\"name\":\"Dr. Alma Santos\",\"age\":40,\"contact\":\"09170009999\",\"schedules\":" + week + "}"),
                row("DOCTOR_UPDATED", "SUCCESS", "rita", "DOCTOR", dA));
        expect("doctor schedule changed", () -> call(rita, HttpMethod.PUT, "/api/doctors/" + dA,
                        "{\"name\":\"Dr. Alma Santos\",\"age\":40,\"contact\":\"09170009999\",\"schedules\":"
                                + "[{\"dayOfWeek\":\"MONDAY\",\"startTime\":\"09:00\",\"endTime\":\"12:00\"}]}"),
                row("DOCTOR_SCHEDULE_CHANGED", "SUCCESS", "rita", "DOCTOR", dA));
        var spare = newDoctor("Dr. Spare", "09177770000");
        expect("doctor deleted", () -> call(rita, HttpMethod.DELETE, "/api/doctors/" + spare.getId(), null),
                row("DOCTOR_DELETED", "SUCCESS", "rita", "DOCTOR", spare.getId()));

        // ---- appointments and payments
        String a1 = String.valueOf(apptA1.getId());
        expect("availability", () -> get(rita, "/api/appointments/availability?date=" + LocalDate.now().plusDays(3)),
                row("AVAILABILITY_VIEWED", "SUCCESS", "rita", null, null));
        expect("appointment booked", () -> post(rita, "/api/appointments",
                        "{\"patientId\":%d,\"doctorId\":%d,\"appointmentDate\":\"%s\",\"startTime\":\"13:00\",\"paymentMethod\":\"CASH\"}"
                                .formatted(patient3.getId(), doctorB.getId(), LocalDate.now().plusDays(3))),
                row("APPOINTMENT_BOOKED", "SUCCESS", "rita", "APPOINTMENT", "*"));
        expect("appointment list", () -> get(docA, "/api/appointments"), row("APPOINTMENT_LIST_VIEWED", "SUCCESS", doc, null, null));
        expect("appointment completed", () -> call(docA, HttpMethod.PATCH, "/api/appointments/" + a1 + "/complete", null),
                row("APPOINTMENT_COMPLETED", "SUCCESS", doc, "APPOINTMENT", a1));
        expect("payment recorded", () -> post(rita, "/api/appointments/" + a1 + "/payment",
                        "{\"amount\":500,\"method\":\"CASH\",\"receivedBy\":\"Rita\"}"),
                row("PAYMENT_RECORDED", "SUCCESS", "rita", "APPOINTMENT", a1));
        expect("payment list", () -> get(rita, "/api/payments"), row("PAYMENT_LIST_VIEWED", "SUCCESS", "rita", null, null));
        expect("appointment cancelled", () -> call(rita, HttpMethod.DELETE, "/api/appointments/" + apptB2.getId(), null),
                row("APPOINTMENT_CANCELLED", "SUCCESS", "rita", "APPOINTMENT", apptB2.getId()));

        double completeness = 100.0 * (scenarios - problems.size()) / scenarios;
        System.out.printf("AUDIT COMPLETENESS: %d of %d scenarios wrote exactly the expected rows (%.1f%%)%n",
                scenarios - problems.size(), scenarios, completeness);
        assertThat(problems).as("audit rows that were missing, extra or wrong").isEmpty();
        assertThat(AppointmentStatus.PAID).isNotNull();
    }
}
