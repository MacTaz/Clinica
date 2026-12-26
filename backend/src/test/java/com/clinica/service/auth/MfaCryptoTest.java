package com.clinica.service.auth;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class MfaCryptoTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    void roundTripsAndNeverStoresThePlainSecret() {
        MfaCrypto crypto = new MfaCrypto(KEY);
        byte[] secret = "12345678901234567890".getBytes();
        byte[] stored = crypto.encrypt(secret);
        assertFalse(Arrays.equals(secret, Arrays.copyOfRange(stored, 12, 12 + secret.length)));
        assertArrayEquals(secret, crypto.decrypt(stored));
    }

    @Test
    void refusesAMissingOrShortKey() {
        assertThrows(IllegalStateException.class, () -> new MfaCrypto(""));
        assertThrows(IllegalStateException.class, () -> new MfaCrypto(Base64.getEncoder().encodeToString(new byte[16])));
    }

    @Test
    void detectsTampering() {
        MfaCrypto crypto = new MfaCrypto(KEY);
        byte[] stored = crypto.encrypt("12345678901234567890".getBytes());
        stored[stored.length - 1] ^= 1;
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(stored));
    }
}
