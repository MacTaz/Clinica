package com.clinica.dto.admin;

/** firstBrokenId and reason are null when the chain is intact. */
public record ChainVerificationResponse(boolean valid, long checked, Long firstBrokenId, String reason) {
}
