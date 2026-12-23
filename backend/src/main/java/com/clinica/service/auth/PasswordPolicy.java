package com.clinica.service.auth;

import com.clinica.exception.InvalidRecordDataException;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;

/**
 * Password rules from docs/SECURITY_SPEC.md 5.1. The frontend mirrors them for feedback only.
 * Length, one letter, one digit, not the username, not on the common list. No other composition rules.
 */
@Component
public class PasswordPolicy {

    static final int MIN_LENGTH = 12;
    static final int MAX_LENGTH = 64;
    static final int MAX_BYTES = 72; // BCrypt ignores anything past 72 bytes; never truncate silently

    private final Set<String> common = new HashSet<>();

    public PasswordPolicy() {
        try (InputStream in = getClass().getResourceAsStream("/security/common-passwords.txt")) {
            if (in == null) {
                throw new IllegalStateException("security/common-passwords.txt is missing from the classpath");
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            reader.lines().map(String::trim).filter(line -> !line.isEmpty() && !line.startsWith("#"))
                    .forEach(line -> common.add(line.toLowerCase(Locale.ROOT)));
        } catch (IOException e) {
            throw new IllegalStateException("Could not read the common password list", e);
        }
    }

    /** @throws InvalidRecordDataException (HTTP 400) with the first rule that is broken */
    public void validate(String password, String username) {
        if (password == null || password.length() < MIN_LENGTH) {
            throw new InvalidRecordDataException("Password must be at least " + MIN_LENGTH + " characters.");
        }
        if (password.length() > MAX_LENGTH) {
            throw new InvalidRecordDataException("Password must be at most " + MAX_LENGTH + " characters.");
        }
        if (password.getBytes(StandardCharsets.UTF_8).length > MAX_BYTES) {
            throw new InvalidRecordDataException("Password is too long once encoded (72 bytes at most).");
        }
        if (password.codePoints().noneMatch(Character::isLetter)) {
            throw new InvalidRecordDataException("Password must contain at least one letter.");
        }
        if (password.codePoints().noneMatch(Character::isDigit)) {
            throw new InvalidRecordDataException("Password must contain at least one digit.");
        }
        String lower = password.toLowerCase(Locale.ROOT);
        if (username != null && !username.isBlank() && lower.contains(username.toLowerCase(Locale.ROOT))) {
            throw new InvalidRecordDataException("Password must not contain your username.");
        }
        if (common.contains(lower)) {
            throw new InvalidRecordDataException("That password is too common. Choose a different one.");
        }
    }
}
