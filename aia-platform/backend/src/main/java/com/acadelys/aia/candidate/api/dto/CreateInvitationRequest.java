package com.acadelys.aia.candidate.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * Invitation creation/resend parameters.
 *
 * @param expiresInDays validity window in days (1–90); defaults to 7
 */
public record CreateInvitationRequest(@Min(1) @Max(90) Integer expiresInDays) {

    public static final int DEFAULT_EXPIRY_DAYS = 7;

    public int expiryDaysOrDefault() {
        return expiresInDays == null ? DEFAULT_EXPIRY_DAYS : expiresInDays;
    }
}
