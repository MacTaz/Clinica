package com.clinica.service.auth;

import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.user.UserRepository;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Creates the first ADMIN from environment variables when none exists (docs/SECURITY_SPEC.md 9.5).
 * Startup fails if they are missing or the password breaks the policy, so there is never a default credential.
 */
@Component
public class InitialAdminInitializer implements ApplicationRunner {

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final AuditService audit;
    private final String username;
    private final String password;

    public InitialAdminInitializer(UserRepository users, PasswordEncoder encoder, PasswordPolicy policy,
                                   AuditService audit,
                                   @Value("${clinica.admin.username:}") String username,
                                   @Value("${clinica.admin.initial-password:}") String password) {
        this.users = users;
        this.encoder = encoder;
        this.policy = policy;
        this.audit = audit;
        this.username = username.trim();
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.existsByRole(Role.ADMIN)) {
            return;
        }
        if (username.isEmpty() || password.isEmpty()) {
            throw new IllegalStateException(
                    "No ADMIN account exists. Set CLINICA_ADMIN_USERNAME and CLINICA_ADMIN_INITIAL_PASSWORD (see backend/.env.example).");
        }
        if (!username.matches("[A-Za-z0-9._-]{3,50}")) {
            throw new IllegalStateException("CLINICA_ADMIN_USERNAME must be 3-50 letters, digits, dots, dashes or underscores.");
        }
        policy.validate(password, username); // throws with the broken rule, which stops startup

        User admin = new User();
        admin.setUsername(username);
        admin.setFullName("Clinic Administrator");
        admin.setRole(Role.ADMIN);
        admin.setPasswordHash(encoder.encode(password));
        admin.setMustChangePassword(true);
        users.save(admin);
        audit.record("USER_CREATED", AuditOutcome.SUCCESS, Actor.ANONYMOUS, "USER", admin.getId().toString(),
                Map.of("role", "ADMIN", "source", "startup"));
    }
}
