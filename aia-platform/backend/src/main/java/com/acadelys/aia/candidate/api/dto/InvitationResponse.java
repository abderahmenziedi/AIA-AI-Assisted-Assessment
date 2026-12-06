package com.acadelys.aia.candidate.api.dto;

import com.acadelys.aia.candidate.domain.InvitationStatus;
import java.time.LocalDateTime;

/**
 * Recruiter view of one invitation. {@code invitationUrl} — the only place
 * the raw token ever appears — is non-null exclusively in the direct
 * response of a create/resend call; list and detail reads always return it
 * as null because the token is not stored anywhere. The hash is never
 * exposed.
 */
public record InvitationResponse(
        String id,
        String applicationId,
        InvitationStatus status,
        LocalDateTime expiresAt,
        LocalDateTime sentAt,
        LocalDateTime openedAt,
        LocalDateTime consumedAt,
        LocalDateTime revokedAt,
        LocalDateTime createdAt,
        String invitationUrl) {
}
