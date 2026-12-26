package com.clinica.dto.auth;

public record MfaSetupResponse(String secret, String otpauthUri) {
}
