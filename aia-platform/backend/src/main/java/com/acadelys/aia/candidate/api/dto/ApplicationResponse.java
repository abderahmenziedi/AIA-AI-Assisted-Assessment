package com.acadelys.aia.candidate.api.dto;

import com.acadelys.aia.candidate.domain.ApplicationSource;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import java.time.LocalDateTime;

/**
 * One application with its candidate, job and current invitation summary —
 * the shape used by job candidate lists, candidate detail and application
 * reads. {@code invitation} is null while none has been issued.
 */
public record ApplicationResponse(
        String id,
        CandidateRef candidate,
        JobRef job,
        ApplicationStatus status,
        ApplicationSource source,
        InvitationSummary invitation,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    /** Candidate identity as visible to the organization. */
    public record CandidateRef(String id, String fullName, String email) {
    }

    /** The job this application targets. */
    public record JobRef(String id, String title) {
    }

    /**
     * Current (latest) invitation state. The status is the effective one:
     * an overdue invitation reads EXPIRED even before its lazy transition
     * is persisted. Token material is never part of this shape.
     */
    public record InvitationSummary(
            String id,
            com.acadelys.aia.candidate.domain.InvitationStatus status,
            LocalDateTime expiresAt,
            LocalDateTime sentAt) {
    }
}
