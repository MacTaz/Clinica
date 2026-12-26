package com.clinica.service.auth;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** RFC 6238 TOTP: HMAC-SHA1, 6 digits, 30 second step, +/-1 step of clock drift (docs/SECURITY_SPEC.md 5.2). */
@Component
public class TotpService {

    static final int STEP_SECONDS = 30;
    static final int DIGITS = 6;
    static final int ALLOWED_DRIFT_STEPS = 1;
    private static final String BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";

    private final SecureRandom random = new SecureRandom();
    private final Clock clock;

    public TotpService(Clock clock) {
        this.clock = clock;
    }

    /** 160 random bits. */
    public byte[] newSecret() {
        byte[] secret = new byte[20];
        random.nextBytes(secret);
        return secret;
    }

    /**
     * Returns the time-step the code belongs to, or empty when the code is wrong or a replay
     * (its step is not later than {@code lastAcceptedStep}).
     */
    public OptionalLong verify(byte[] secret, String code, Long lastAcceptedStep) {
        if (code == null || !code.matches("\\d{6}")) {
            return OptionalLong.empty();
        }
        long current = Instant.now(clock).getEpochSecond() / STEP_SECONDS;
        byte[] given = code.getBytes();
        OptionalLong match = OptionalLong.empty();
        for (long step = current - ALLOWED_DRIFT_STEPS; step <= current + ALLOWED_DRIFT_STEPS; step++) {
            boolean equal = MessageDigest.isEqual(given, codeFor(secret, step).getBytes());
            boolean fresh = lastAcceptedStep == null || step > lastAcceptedStep;
            if (equal && fresh) {
                match = OptionalLong.of(step);
            }
        }
        return match;
    }

    static String codeFor(byte[] secret, long step) {
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret, "HmacSHA1"));
            byte[] hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array());
            int offset = hash[hash.length - 1] & 0x0f;
            int binary = ((hash[offset] & 0x7f) << 24) | ((hash[offset + 1] & 0xff) << 16)
                    | ((hash[offset + 2] & 0xff) << 8) | (hash[offset + 3] & 0xff);
            return String.format("%0" + DIGITS + "d", binary % 1_000_000);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // HmacSHA1 is always available
        }
    }

    public static String base32(byte[] data) {
        StringBuilder out = new StringBuilder();
        int buffer = 0;
        int bits = 0;
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff);
            bits += 8;
            while (bits >= 5) {
                out.append(BASE32.charAt((buffer >> (bits - 5)) & 31));
                bits -= 5;
            }
        }
        if (bits > 0) {
            out.append(BASE32.charAt((buffer << (5 - bits)) & 31));
        }
        return out.toString();
    }

    public static String otpauthUri(String username, byte[] secret) {
        return "otpauth://totp/Clinica:" + username + "?secret=" + base32(secret) + "&issuer=Clinica";
    }
}
