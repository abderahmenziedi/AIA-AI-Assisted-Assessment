package com.acadelys.aia.candidate.api.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * "Add candidate to this job" — the single creation path of this phase.
 * Creates the application and, when the (normalized) email is unknown,
 * the global candidate record in the same transaction. A known email
 * reuses the existing candidate; the stored identity is never overwritten.
 *
 * @param email    candidate email (normalized server-side)
 * @param fullName candidate display name
 * @param phone    optional phone number
 */
public record CreateApplicationRequest(
        @NotBlank @Email @Size(max = 320) String email,
        @NotBlank @Size(max = 160) String fullName,
        @Size(max = 40) String phone) {
}
