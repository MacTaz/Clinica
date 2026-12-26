package com.clinica.service.admin;

import com.clinica.dto.admin.CreateUserRequest;
import com.clinica.dto.admin.CreatedUserResponse;
import com.clinica.dto.admin.DoctorOptionResponse;
import com.clinica.dto.admin.TemporaryPasswordResponse;
import com.clinica.dto.admin.UpdateUserRequest;
import com.clinica.dto.admin.UserResponse;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.exception.ResourceInUseException;
import com.clinica.exception.ResourceNotFoundException;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.doctor.DoctorRepository;
import com.clinica.repository.user.UserRepository;
import com.clinica.security.AuthUser;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import com.clinica.service.auth.PasswordPolicy;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.security.core.session.SessionInformation;
import org.springframework.security.core.session.SessionRegistry;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Account administration (docs/SECURITY_SPEC.md 4 and 8.1). The caller is always passed in from the
 * authenticated principal, never from the request. An admin cannot turn these actions on their own account,
 * and the last enabled ADMIN can never be demoted or disabled.
 */
@Service
public class UserAdminService {

    private static final String LETTERS = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz"; // no look-alikes
    private static final String DIGITS = "23456789";
    private static final int TEMP_PASSWORD_LENGTH = 16;

    private final UserRepository users;
    private final DoctorRepository doctors;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final AuditService audit;
    private final SessionRegistry sessionRegistry;
    private final SecureRandom random = new SecureRandom();

    public UserAdminService(UserRepository users, DoctorRepository doctors, PasswordEncoder encoder,
                            PasswordPolicy policy, AuditService audit, SessionRegistry sessionRegistry) {
        this.users = users;
        this.doctors = doctors;
        this.encoder = encoder;
        this.policy = policy;
        this.audit = audit;
        this.sessionRegistry = sessionRegistry;
    }

    @Transactional(readOnly = true)
    public List<UserResponse> list() {
        return users.findAllByOrderByFullNameAsc().stream().map(UserResponse::of).toList();
    }

    @Transactional(readOnly = true)
    public List<DoctorOptionResponse> doctorOptions() {
        return doctors.findAll().stream().map(d -> new DoctorOptionResponse(d.getId(), d.getName())).toList();
    }

    @Transactional
    public CreatedUserResponse create(AuthUser caller, CreateUserRequest request) {
        String username = request.username().trim();
        if (users.existsByUsername(username)) {
            throw new ResourceInUseException("That username is already taken.");
        }
        checkDoctorLink(request.role(), request.doctorId(), null);

        String temporaryPassword = newTemporaryPassword(username);
        User user = new User();
        user.setUsername(username);
        user.setFullName(request.fullName().trim());
        user.setRole(request.role());
        user.setDoctorId(request.doctorId());
        user.setPasswordHash(encoder.encode(temporaryPassword));
        user.setMustChangePassword(true);
        users.save(user);

        audit.record("USER_CREATED", AuditOutcome.SUCCESS, Actor.of(caller), "USER", user.getId().toString(),
                Map.of("role", user.getRole().name(), "doctorLinked", user.getDoctorId() != null));
        return new CreatedUserResponse(UserResponse.of(user), temporaryPassword);
    }

    @Transactional
    public UserResponse update(AuthUser caller, Long id, UpdateUserRequest request) {
        User user = load(id);
        boolean roleChanged = user.getRole() != request.role();
        boolean linkChanged = !Objects.equals(user.getDoctorId(), request.doctorId());
        String fullName = request.fullName().trim();
        boolean nameChanged = !user.getFullName().equals(fullName);

        if (roleChanged) {
            requireNotSelf(caller, user);
            if (user.getRole() == Role.ADMIN) {
                requireAnotherEnabledAdmin(user);
            }
        }
        checkDoctorLink(request.role(), request.doctorId(), user.getId());

        Role oldRole = user.getRole();
        user.setFullName(fullName);
        user.setRole(request.role());
        user.setDoctorId(request.doctorId());

        Actor actor = Actor.of(caller);
        String target = user.getId().toString();
        if (roleChanged) {
            audit.record("ROLE_CHANGED", AuditOutcome.SUCCESS, actor, "USER", target,
                    Map.of("from", oldRole.name(), "to", user.getRole().name()));
        }
        if (linkChanged) {
            audit.record("DOCTOR_LINK_CHANGED", AuditOutcome.SUCCESS, actor, "USER", target,
                    Map.of("linked", user.getDoctorId() != null));
        }
        if (nameChanged) {
            audit.record("USER_UPDATED", AuditOutcome.SUCCESS, actor, "USER", target, Map.of("fields", List.of("fullName")));
        }
        if (roleChanged || linkChanged) {
            endSessions(user); // the old role and link are baked into the session
        }
        return UserResponse.of(user);
    }

    @Transactional
    public UserResponse disable(AuthUser caller, Long id) {
        User user = load(id);
        requireNotSelf(caller, user);
        if (user.getRole() == Role.ADMIN && user.isEnabled()) {
            requireAnotherEnabledAdmin(user);
        }
        user.setEnabled(false);
        endSessions(user);
        audit.record("USER_DISABLED", AuditOutcome.SUCCESS, Actor.of(caller), "USER", user.getId().toString(), null);
        return UserResponse.of(user);
    }

    @Transactional
    public UserResponse enable(AuthUser caller, Long id) {
        User user = load(id);
        user.setEnabled(true);
        audit.record("USER_ENABLED", AuditOutcome.SUCCESS, Actor.of(caller), "USER", user.getId().toString(), null);
        return UserResponse.of(user);
    }

    @Transactional
    public UserResponse unlock(AuthUser caller, Long id) {
        User user = load(id);
        requireNotSelf(caller, user);
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        audit.record("ACCOUNT_UNLOCKED", AuditOutcome.SUCCESS, Actor.of(caller), "USER", user.getId().toString(),
                Map.of("reason", "admin"));
        return UserResponse.of(user);
    }

    /** New random password, returned once; the person must change it at their next sign-in. */
    @Transactional
    public TemporaryPasswordResponse resetPassword(AuthUser caller, Long id) {
        User user = load(id);
        requireNotSelf(caller, user);
        String temporaryPassword = newTemporaryPassword(user.getUsername());
        user.setPasswordHash(encoder.encode(temporaryPassword));
        user.setMustChangePassword(true);
        endSessions(user);
        audit.record("PASSWORD_RESET_BY_ADMIN", AuditOutcome.SUCCESS, Actor.of(caller), "USER",
                user.getId().toString(), null); // the password itself is never logged
        return new TemporaryPasswordResponse(temporaryPassword);
    }

    /** For a lost phone: clears the authenticator so the person enrolls a new one at next sign-in. */
    @Transactional
    public UserResponse resetMfa(AuthUser caller, Long id) {
        User user = load(id);
        requireNotSelf(caller, user);
        user.setMfaSecretEnc(null);
        user.setMfaEnabled(false);
        user.setMfaLastStep(null);
        endSessions(user);
        audit.record("MFA_RESET_BY_ADMIN", AuditOutcome.SUCCESS, Actor.of(caller), "USER", user.getId().toString(), null);
        return UserResponse.of(user);
    }

    private User load(Long id) {
        return users.findByIdForUpdate(id).orElseThrow(() -> new ResourceNotFoundException("User not found."));
    }

    private static void requireNotSelf(AuthUser caller, User target) {
        if (caller.id().equals(target.getId())) {
            throw new InvalidRecordDataException("You cannot do this to your own account.");
        }
    }

    private void requireAnotherEnabledAdmin(User target) {
        long enabledAdmins = users.countByRoleAndEnabled(Role.ADMIN, true);
        boolean targetCounts = target.isEnabled() && target.getRole() == Role.ADMIN;
        if (enabledAdmins - (targetCounts ? 1 : 0) < 1) {
            throw new ResourceInUseException("There must always be at least one enabled administrator.");
        }
    }

    /** A DOCTOR account links to exactly one doctor record, and each record backs at most one account. */
    private void checkDoctorLink(Role role, Long doctorId, Long selfId) {
        if (role != Role.DOCTOR) {
            if (doctorId != null) {
                throw new InvalidRecordDataException("Only a doctor account can be linked to a doctor record.");
            }
            return;
        }
        if (doctorId == null) {
            throw new InvalidRecordDataException("A doctor account must be linked to a doctor record.");
        }
        if (!doctors.existsById(doctorId)) {
            throw new InvalidRecordDataException("That doctor record does not exist.");
        }
        if (users.existsByDoctorIdAndIdNot(doctorId, selfId == null ? -1L : selfId)) {
            throw new ResourceInUseException("That doctor already has an account.");
        }
    }

    /** Forces the person to sign in again, so a changed role, link, password or authenticator applies at once. */
    private void endSessions(User user) {
        AuthUser principal = new AuthUser(user.getId(), user.getUsername(), user.getFullName(), user.getRole(), user.getDoctorId());
        sessionRegistry.getAllSessions(principal, false).forEach(SessionInformation::expireNow);
    }

    private String newTemporaryPassword(String username) {
        List<Character> chars = new ArrayList<>();
        chars.add(DIGITS.charAt(random.nextInt(DIGITS.length())));
        chars.add(LETTERS.charAt(random.nextInt(LETTERS.length())));
        String all = LETTERS + DIGITS;
        while (chars.size() < TEMP_PASSWORD_LENGTH) {
            chars.add(all.charAt(random.nextInt(all.length())));
        }
        java.util.Collections.shuffle(chars, random);
        StringBuilder password = new StringBuilder();
        chars.forEach(password::append);
        policy.validate(password.toString(), username); // generated, but held to the same rules
        return password.toString();
    }
}
