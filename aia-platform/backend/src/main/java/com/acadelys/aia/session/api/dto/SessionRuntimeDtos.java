package com.acadelys.aia.session.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Candidate-facing runtime DTOs. STRICTLY key-free: no answer keys, no
 * hidden test references, no grading points, no internal ids — the only
 * question identifier exposed is the question's public ULID, and the only
 * step identifier is its 1-based order inside the session.
 *
 * <p>{@code serverTime} accompanies every state so the frontend renders
 * countdowns relative to the authoritative clock instead of trusting the
 * device clock; the backend re-checks deadlines on every mutation.</p>
 */
public final class SessionRuntimeDtos {

    private SessionRuntimeDtos() {
    }

    /**
     * Full runtime state — everything a reload needs to restore the
     * assessment: progress, timers and (while a step runs) its questions
     * with the saved answers.
     */
    public record RuntimeState(
            String status,
            String jobTitle,
            String organizationName,
            String candidateName,
            LocalDateTime serverTime,
            LocalDateTime startedAt,
            LocalDateTime expiresAt,
            LocalDateTime completedAt,
            int totalSteps,
            int completedSteps,
            Integer currentStepOrder,
            List<StepSummary> steps,
            StepDetail currentStep) {

        public RuntimeState {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }
    }

    /** Progress row — no question content before the step is entered. */
    public record StepSummary(int order, String title, String type, Integer durationSec,
            String status, int questionCount) {
    }

    /**
     * The active step. Questions are only present while the step is
     * IN_PROGRESS — an AVAILABLE step shows its intro (title, duration)
     * without revealing content, so the timer can never be gamed by
     * reading ahead.
     */
    public record StepDetail(int order, String title, String type, Integer durationSec,
            String status, LocalDateTime startedAt, LocalDateTime expiresAt,
            List<QuestionView> questions) {

        public StepDetail {
            questions = questions == null ? null : List.copyOf(questions);
        }
    }

    /** One question, pinned version, candidate-safe fields only. */
    public record QuestionView(
            String questionId,
            int versionNo,
            String type,
            String title,
            String statement,
            Integer durationHintSec,
            QcmView qcm,
            DesignBrief design,
            List<CodeTaskView> code,
            AnswerView answer) {

        public QuestionView {
            code = code == null ? null : List.copyOf(code);
        }
    }

    /** QCM rendering data — never the correct option ids. */
    public record QcmView(String mode, List<QcmOptionView> options) {

        public QcmView {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    public record QcmOptionView(String id, String text) {
    }

    /** SYSTEM_DESIGN brief — requirements/constraints, no grading points. */
    public record DesignBrief(List<String> requirements, List<String> constraints,
            String deliverable) {

        public DesignBrief {
            requirements = requirements == null ? List.of() : List.copyOf(requirements);
            constraints = constraints == null ? List.of() : List.copyOf(constraints);
        }
    }

    /** CODE/DEBUG task — language + starter code; never test bundle refs. */
    public record CodeTaskView(String language, String starterCode) {
    }

    /** The candidate's own saved answer (restored on reload). */
    public record AnswerView(JsonNode payload, int serverVersion, LocalDateTime savedAt,
            LocalDateTime submittedAt) {
    }

    /** Autosave request: the typed payload document only. */
    public record SaveAnswerRequest(JsonNode payload) {
    }

    /** Autosave confirmation — echoed server version for idempotency. */
    public record SaveAnswerResponse(LocalDateTime savedAt, int serverVersion) {
    }
}
