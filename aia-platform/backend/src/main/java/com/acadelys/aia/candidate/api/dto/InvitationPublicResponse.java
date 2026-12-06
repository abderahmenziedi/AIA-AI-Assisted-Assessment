package com.acadelys.aia.candidate.api.dto;

import com.acadelys.aia.candidate.domain.InvitationStatus;
import java.time.LocalDateTime;

/**
 * Candidate-facing invitation resolution — deliberately minimal (§15 of
 * the phase brief): who invited, for which role, what to expect and until
 * when. No internal ids, no recruiter data, no question/scoring material.
 *
 * @param status        effective invitation status
 * @param organizationName inviting organization display name
 * @param jobTitle      role title
 * @param candidateName invitee display name (the token holder's own record)
 * @param expiresAt     invitation deadline
 * @param assessment    pipeline preview, or null when no pipeline is active
 */
public record InvitationPublicResponse(
        InvitationStatus status,
        String organizationName,
        String jobTitle,
        String candidateName,
        LocalDateTime expiresAt,
        AssessmentPreview assessment) {

    /**
     * Safe pipeline summary: step count and total timed duration only.
     *
     * @param stepCount        number of assessment steps
     * @param totalDurationSec sum of the timed steps, null when untimed
     */
    public record AssessmentPreview(int stepCount, Integer totalDurationSec) {
    }
}
