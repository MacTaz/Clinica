package com.clinica.support;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;

import com.clinica.model.appointment.Appointment;
import com.clinica.model.appointment.AppointmentStatus;
import com.clinica.model.doctor.Doctor;
import com.clinica.model.doctor.DoctorSchedule;
import com.clinica.model.patient.Patient;
import com.clinica.model.payment.PaymentMethod;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.appointment.AppointmentRepository;
import com.clinica.repository.doctor.DoctorRepository;
import com.clinica.repository.patient.PatientRepository;
import com.clinica.repository.user.UserRepository;
import com.clinica.security.AuthSessions;
import com.clinica.security.AuthUser;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real application, real MySQL (docs/SECURITY_SPEC.md 12). Every test starts from the same small clinic:
 * an admin, a receptionist and two doctors with accounts, three patients, and appointments that link
 * patient 1 to doctor A and patient 2 to doctor B. Patient 3 is linked to nobody.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestClockConfig.class)
@ExtendWith(EvidenceExtension.class)
public abstract class IntegrationTestBase {

    public static final String PASSWORD = "fixture-password-1234";

    @Autowired protected WebApplicationContext context;
    @Autowired protected MutableClock clock;
    @Autowired protected JsonMapper json;
    @Autowired protected JdbcTemplate jdbc;
    @Autowired protected PasswordEncoder encoder;
    @Autowired protected UserRepository users;
    @Autowired protected DoctorRepository doctors;
    @Autowired protected PatientRepository patients;
    @Autowired protected AppointmentRepository appointments;

    protected MockMvc mvc;

    protected User admin;
    protected User rita; // receptionist
    protected User docA; // doctor account linked to doctorA
    protected User docB;
    protected Doctor doctorA;
    protected Doctor doctorB;
    protected Patient patient1; // linked to doctor A
    protected Patient patient2; // linked to doctor B
    protected Patient patient3; // linked to nobody
    protected Appointment apptA1; // doctor A, patient 1
    protected Appointment apptB2; // doctor B, patient 2

    private static String passwordHash;

    @BeforeEach
    void resetWorld() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
        clock.reset();
        for (String table : List.of("payments", "appointments", "patient_medical_history", "patients", "users",
                "doctor_schedules", "doctors")) {
            jdbc.update("DELETE FROM " + table);
        }
        seed();
    }

    private void seed() {
        if (passwordHash == null) {
            passwordHash = encoder.encode(PASSWORD); // BCrypt cost 12 is slow: do it once
        }
        doctorA = newDoctor("Dr. Alma Santos", "09170000001");
        doctorB = newDoctor("Dr. Ben Cruz", "09170000002");
        admin = newUser("admin1", Role.ADMIN, null);
        rita = newUser("rita", Role.RECEPTIONIST, null);
        docA = newUser("docalma", Role.DOCTOR, doctorA.getId());
        docB = newUser("docben", Role.DOCTOR, doctorB.getId());
        patient1 = newPatient("Pia Garcia", "09180000001");
        patient2 = newPatient("Paolo Reyes", "09180000002");
        patient3 = newPatient("Pam Torres", "09180000003");
        apptA1 = newAppointment(patient1, doctorA, LocalTime.of(9, 0));
        apptB2 = newAppointment(patient2, doctorB, LocalTime.of(9, 0));
    }

    // ---- fixtures ---------------------------------------------------------------------------------------------

    protected User newUser(String username, Role role, Long doctorId) {
        User user = new User();
        user.setUsername(username);
        user.setFullName(username + " Fixture");
        user.setRole(role);
        user.setDoctorId(doctorId);
        user.setPasswordHash(passwordHash);
        user.setMustChangePassword(false);
        return users.save(user);
    }

    /** A fully set up account that can sign in with PASSWORD and a code from the returned secret. */
    protected User newEnrolledUser(String username, Role role, byte[] secret) {
        User user = newUser(username, role, null);
        user.setMfaSecretEnc(context.getBean(com.clinica.service.auth.MfaCrypto.class).encrypt(secret));
        user.setMfaEnabled(true);
        return users.save(user);
    }

    protected Doctor newDoctor(String name, String contact) {
        Doctor doctor = new Doctor();
        doctor.setName(name);
        doctor.setAge(40);
        doctor.setContact(contact);
        List<DoctorSchedule> week = new ArrayList<>();
        for (DayOfWeek day : DayOfWeek.values()) {
            DoctorSchedule s = new DoctorSchedule();
            s.setDayOfWeek(day);
            s.setStartTime(LocalTime.of(8, 0));
            s.setEndTime(LocalTime.of(17, 0));
            week.add(s);
        }
        doctor.setSchedule(week);
        return doctors.save(doctor);
    }

    protected Patient newPatient(String name, String contact) {
        Patient patient = new Patient();
        patient.setName(name);
        patient.setAge(30);
        patient.setContact(contact);
        patient.setAilment("cough");
        return patients.save(patient);
    }

    protected Appointment newAppointment(Patient patient, Doctor doctor, LocalTime at) {
        Appointment a = new Appointment();
        a.setPatient(patient);
        a.setDoctor(doctor);
        a.setAppointmentDate(LocalDate.now().plusDays(1));
        a.setStartTime(at);
        a.setStatus(AppointmentStatus.SCHEDULED);
        a.setPaymentMethod(PaymentMethod.CASH);
        a.setAilment("checkup");
        return appointments.save(a);
    }

    // ---- requests ---------------------------------------------------------------------------------------------

    /**
     * Signs a request in as this user, as if the whole login had completed (the login flow has its own tests):
     * a session that carries the sign-in time, and the role's authority.
     */
    protected RequestPostProcessor as(User user) {
        RequestPostProcessor principal = authentication(UsernamePasswordAuthenticationToken.authenticated(
                AuthUser.of(user), null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole().name()))));
        return request -> {
            MockHttpSession session = new MockHttpSession();
            session.setAttribute(AuthSessions.AUTH_TIME, clock.instant());
            request.setSession(session);
            return principal.postProcessRequest(request);
        };
    }

    /** One call, with the CSRF token a real browser would send so only authorization decides the outcome. */
    protected ResultActions call(User as, HttpMethod method, String path, String body) throws Exception {
        MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(method, path).with(csrf());
        if (as != null) {
            request.with(as(as));
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }

    protected ResultActions get(User as, String path) throws Exception {
        return call(as, HttpMethod.GET, path, null);
    }

    protected ResultActions post(User as, String path, String body) throws Exception {
        return call(as, HttpMethod.POST, path, body);
    }

    protected JsonNode body(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    protected int status(ResultActions result) {
        return result.andReturn().getResponse().getStatus();
    }

    protected long auditCount(String action) {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ?", Long.class, action);
        return n == null ? 0 : n;
    }

    protected long lastAuditId() {
        Long id = jdbc.queryForObject("SELECT COALESCE(MAX(id), 0) FROM audit_log", Long.class);
        return id == null ? 0 : id;
    }
}
