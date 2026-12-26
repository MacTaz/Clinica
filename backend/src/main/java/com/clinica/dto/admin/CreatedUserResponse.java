package com.clinica.dto.admin;

/** The temporary password is returned this once and is never stored or logged in clear. */
public record CreatedUserResponse(UserResponse user, String temporaryPassword) {
}
