package com.acadelys.aia.session.api.dto;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Recruiter/interviewer inspection view of one application's assessment
 * session: lifecycle, timing and per-step progress. Deliberately contains
 * no candidate answer content — evidence review belongs to the future
 * scoring/report phases.
 */
public record SessionRecruiterResponse(
        String id,
        String applicationId,
        String status,
        Integer pipelineVersionNo,
        LocalDateTime createdAt,
        LocalDateTime startedAt,
        LocalDateTime expiresAt,
        LocalDateTime completedAt,
        LocalDateTime lastActivityAt,
        int totalSteps,
        int completedSteps,
        List<StepProgress> steps) {

    public SessionRecruiterResponse {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }

    /** Progress of one snapshotted step. */
    public record StepProgress(int order, String title, String type, String status,
            LocalDateTime startedAt, LocalDateTime completedAt,
            int questionCount, int answeredCount) {
    }
}
