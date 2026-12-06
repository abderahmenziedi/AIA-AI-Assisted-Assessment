package com.acadelys.aia.workspace.api.dto;

import com.acadelys.aia.workspace.domain.DecisionType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * API shapes of the application workspace (P10). Read shapes are composed
 * from existing P6–P9 records; only notes and decisions are new writes.
 * No internal database id ever appears here — only public ULIDs, names
 * and states.
 */
public final class WorkspaceDtos {

    private WorkspaceDtos() {
    }

    // ------------------------------------------------------------------
    // Workspace view (header / summary / pipeline / decision state)
    // ------------------------------------------------------------------

    /** Everything the workspace header and summary need in one read. */
    public record WorkspaceView(
            String id,
            String status,
            String source,
            LocalDateTime createdAt,
            LocalDateTime updatedAt,
            CandidateInfo candidate,
            JobInfo job,
            InvitationInfo invitation,
            AssessmentInfo assessment,
            ScoreSummary score,
            DecisionState decision,
            long noteCount) {
    }

    /** Candidate identity as visible to the organization. */
    public record CandidateInfo(String id, String fullName, String email, String phone) {
    }

    /** The job this application targets. */
    public record JobInfo(String id, String title, String seniority) {
    }

    /** Latest invitation state (no token material, ever). */
    public record InvitationInfo(String status, LocalDateTime expiresAt, LocalDateTime sentAt) {
    }

    /**
     * The assessment run and its snapshotted pipeline steps — the real
     * pipeline progress of this candidate (never hardcoded stages).
     * Null when no assessment session exists yet.
     */
    public record AssessmentInfo(
            String status,
            LocalDateTime startedAt,
            LocalDateTime completedAt,
            LocalDateTime expiresAt,
            List<StepProgress> steps) {
        public AssessmentInfo {
            steps = List.copyOf(steps);
        }
    }

    /** One snapshotted pipeline step with its runtime status. */
    public record StepProgress(int order, String title, String type, String status,
            LocalDateTime completedAt) {
    }

    /**
     * Compact P9 score state for the summary card. {@code state} is
     * NOT_STARTED when the application has a finished session but no
     * calculation yet; the whole record is null when no session exists.
     * Full breakdown and evidence stay on the P9 endpoints.
     */
    public record ScoreSummary(
            String state,
            String verdict,
            String overriddenVerdict,
            BigDecimal totalPercent,
            BigDecimal totalRaw,
            BigDecimal totalMax,
            BigDecimal evaluatedPercent,
            int skillCount,
            int evaluatedSkillCount,
            int pendingReviewCount,
            LocalDateTime calculatedAt) {
    }

    /** Current decision plus whether a new one is currently possible. */
    public record DecisionState(DecisionView current, boolean blocked, String blockedReason) {
    }

    /** One recorded decision (append-only history row). */
    public record DecisionView(String id, String decision, String reason, String decidedBy,
            LocalDateTime createdAt) {
    }

    /** Body of a decision request. */
    public record DecisionRequest(
            @NotNull DecisionType decision,
            @Size(max = 1000) String reason,
            /**
             * Optimistic concurrency guard: the decision the recruiter was
             * looking at ("NONE" or null when none). A mismatch with the
             * actual current decision fails with 409 DECISION_CONFLICT so
             * two recruiters can never silently overwrite each other.
             */
            String expectedCurrent) {
    }

    // ------------------------------------------------------------------
    // Notes
    // ------------------------------------------------------------------

    /** One internal note. {@code editable} is true for the author only. */
    public record NoteView(String id, String body, String authorName, boolean editable,
            LocalDateTime createdAt, LocalDateTime updatedAt) {
    }

    /** Create/edit body of a note. */
    public record NoteRequest(@NotBlank @Size(max = 4000) String body) {
    }

    // ------------------------------------------------------------------
    // Timeline
    // ------------------------------------------------------------------

    /**
     * One real persisted event, derived from existing records (audit
     * trail, invitations, session, score results, manual evaluations,
     * overrides, decisions, notes). Nothing is fabricated.
     */
    public record TimelineEvent(String type, String summary, String detail, String actorName,
            LocalDateTime at) {
    }

    // ------------------------------------------------------------------
    // Job workspace applications area (metrics + enriched list)
    // ------------------------------------------------------------------

    /** Honest metrics of one job's applications (computed, never faked). */
    public record JobApplicationMetrics(
            long applications,
            long completedAssessments,
            long manualReviews,
            BigDecimal averageScorePercent,
            long hired,
            long rejected) {
    }

    /** One row of the enriched application list. */
    public record ApplicationRow(
            String id,
            String candidateName,
            String candidateEmail,
            String status,
            String assessmentStatus,
            LocalDateTime lastActivityAt,
            String scoreState,
            BigDecimal scorePercent,
            String verdict,
            String decision,
            LocalDateTime createdAt) {
    }
}
