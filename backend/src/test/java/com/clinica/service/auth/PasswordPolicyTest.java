package com.clinica.service.auth;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.clinica.exception.InvalidRecordDataException;
import org.junit.jupiter.api.Test;

class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy();

    private void rejects(String password) {
        assertThrows(InvalidRecordDataException.class, () -> policy.validate(password, "maria"));
    }

    @Test
    void acceptsAPassphraseWithoutSpecialCharactersOrUppercase() {
        assertDoesNotThrow(() -> policy.validate("blue sky over the harbour 7", "maria"));
    }

    @Test
    void rejectsTooShort() {
        rejects("abcdefghij1"); // 11 characters
    }

    @Test
    void acceptsExactlyTwelveAndSixtyFourCharacters() {
        assertDoesNotThrow(() -> policy.validate("abcdefghijk1", "maria"));
        assertDoesNotThrow(() -> policy.validate("a".repeat(63) + "1", "maria"));
    }

    @Test
    void rejectsTooLong() {
        rejects("a".repeat(64) + "1"); // 65 characters
    }

    @Test
    void rejectsMoreThanSeventyTwoBytesEvenWhenShortEnough() {
        rejects("é".repeat(36) + "1"); // 37 characters, 73 bytes
        rejects("€".repeat(24) + "1"); // 25 characters, 73 bytes
    }

    @Test
    void rejectsMissingLetterOrDigit() {
        rejects("123456789012");
        rejects("abcdefghijklmn");
    }

    @Test
    void rejectsPasswordsContainingTheUsernameInAnyCase() {
        rejects("MARIA-clinic-2026-x");
    }

    @Test
    void rejectsCommonPasswordsCaseInsensitively() {
        rejects("Password12345");
    }
}
