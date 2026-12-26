package com.clinica.exception;

/**
 * Sign-in failed (HTTP 401). {@code endsFlow} is true when the account just got locked, so the half-finished
 * sign-in session must be dropped.
 */
public class AuthFailedException extends RuntimeException {

    public static final String BAD_CREDENTIALS = "Invalid username or password.";
    public static final String BAD_CODE = "Invalid verification code.";

    private final boolean endsFlow;

    public AuthFailedException(String message, boolean endsFlow) {
        super(message);
        this.endsFlow = endsFlow;
    }

    public AuthFailedException(String message) {
        this(message, false);
    }

    public boolean endsFlow() {
        return endsFlow;
    }
}
