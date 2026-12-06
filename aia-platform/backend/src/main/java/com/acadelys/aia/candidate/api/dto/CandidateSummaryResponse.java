package com.acadelys.aia.candidate.api.dto;

import java.time.LocalDateTime;

/**
 * Candidate row of the org-wide candidate list.
 *
 * @param id               candidate public ULID
 * @param fullName         display name
 * @param email            normalized email
 * @param applicationCount applications inside the caller's organization
 * @param lastActivityAt   latest application activity in this organization
 * @param createdAt        candidate record creation time
 */
public record CandidateSummaryResponse(
        String id,
        String fullName,
        String email,
        long applicationCount,
        LocalDateTime lastActivityAt,
        LocalDateTime createdAt) {
}
