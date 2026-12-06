package com.acadelys.aia.identity.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Registration payload. Password rules beyond presence are enforced by the
 * configurable {@code PasswordPolicy} in the application layer.
 *
 * @param email    account email (normalized server-side)
 * @param password plaintext password (hashed with Argon2id, never stored)
 * @param fullName display name
 */
public record RegisterRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(max = 128) String password,
        @NotBlank @Size(max = 255) String fullName) {
}
