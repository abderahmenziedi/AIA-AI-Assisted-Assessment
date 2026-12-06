package com.acadelys.aia.scoring.api.dto;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Recruiter-facing scoring DTOs (public ULIDs only, never internal ids).
 * The candidate-safe result lives in {@link CandidateResultResponse} and
 * exposes NOTHING beyond aggregate percentages — no answer keys, no
 * hidden-test data, no configuration, no verdicts, no reviewer notes.
 */
public final class ScoreDtos {

    private ScoreDtos() {
    }

    // ------------------------------------------------------------------
    // Score view (GET /score)
    // ------------------------------------------------------------------

    /**
     * The application's current score state. {@code state} is NOT_STARTED
     * when no calculation exists yet — all result fields are then null.
     */
    public record ScoreView(
            String state,
            String resultId,
            String sessionStatus,
            Integer scoringConfigVersion,
            String verdict,
            OverrideView override,
            TotalsView totals,
            ThresholdsView thresholds,
            List<PenaltyView> penalties,
            List<SkillView> skills,
            List<QuestionScoreView> questions,
            List<HistoryEntry> history,
            LocalDateTime calculatedAt) {
    }

    /** Aggregate totals; partial while manual review is pending. */
    public record TotalsView(BigDecimal raw, BigDecimal max, BigDecimal percent,
            BigDecimal evaluatedPercent) {
    }

    /** The verdict thresholds the calculation used (from its snapshot). */
    public record ThresholdsView(BigDecimal hire, BigDecimal maybe) {
    }

    /** One explicit, attributed penalty applied to the calculation. */
    public record PenaltyView(String reason, BigDecimal points, String actorName, String at) {
    }

    /** A recruiter verdict override — always displayed as such. */
    public record OverrideView(String verdict, String originalVerdict, String reason,
            String actorName, LocalDateTime at) {
    }

    /** One aggregated skill score. */
    public record SkillView(String skillId, String slug, String name, BigDecimal percent,
            BigDecimal weight, BigDecimal weightedPoints, BigDecimal evaluatedPercent,
            int questionCount) {
    }

    /** One question's scoring summary. */
    public record QuestionScoreView(String questionId, int versionNo, int stepOrder,
            String stepTitle, String title, String type, int difficulty, String status,
            String method, BigDecimal rawScore, BigDecimal maxScore, BigDecimal percent,
            List<String> skillNames, int evidenceCount) {
    }

    /** One historical calculation (immutable — old results never change). */
    public record HistoryEntry(String resultId, int configVersion, String status, String verdict,
            BigDecimal totalPercent, LocalDateTime createdAt, boolean current) {
    }

    // ------------------------------------------------------------------
    // Evidence drill-down (GET /score/evidence)
    // ------------------------------------------------------------------

    /** Full evidence behind the current result (recruiter-only). */
    public record EvidenceView(String resultId, List<QuestionEvidenceView> questions) {
    }

    /**
     * One question with its concrete evidence: the frozen answer, the rule
     * explanation, execution records and — when the question is manually
     * reviewable — the rubric template plus any existing evaluation.
     */
    public record QuestionEvidenceView(String questionId, int versionNo, int stepOrder,
            String stepTitle, String title, String statement, String type, int difficulty,
            String status, String method, BigDecimal rawScore, BigDecimal maxScore,
            BigDecimal percent, Map<String, Object> detail, List<QcmOptionView> qcmOptions,
            AnswerEvidence answer, List<EvidenceItem> items, boolean reviewable,
            List<RubricCriterionView> rubric, RubricEvaluationView manualEvaluation) {
    }

    /** One QCM option (id + label) so evidence renders readable text. */
    public record QcmOptionView(String id, String text) {
    }

    /** The candidate's frozen answer snapshot. */
    public record AnswerEvidence(JsonNode payload, LocalDateTime savedAt,
            LocalDateTime submittedAt) {
    }

    /** One evidence link (answer, code run, manual evaluation). */
    public record EvidenceItem(String type, String summary, CodeRunEvidence codeRun) {
    }

    /** Sanitized code-run evidence (aggregate outcome, no hidden detail). */
    public record CodeRunEvidence(String runId, String status, String exitClass,
            Integer testsPassed, Integer testsTotal, Integer durationMs, String language,
            LocalDateTime completedAt) {
    }

    /** One rubric criterion template entry. */
    public record RubricCriterionView(String id, String label, String description, int maxScore,
            BigDecimal weight) {
    }

    /** A saved reviewer rubric evaluation. */
    public record RubricEvaluationView(String evaluationId, List<CriterionScoreView> criteria,
            BigDecimal rawScore, BigDecimal maxScore, BigDecimal percent, String overallNote,
            String reviewerName, LocalDateTime updatedAt) {
    }

    /** One scored rubric criterion. */
    public record CriterionScoreView(String id, String label, int score, int maxScore,
            BigDecimal weight, String note) {
    }

    // ------------------------------------------------------------------
    // Requests
    // ------------------------------------------------------------------

    /** Reviewer rubric submission for one question. */
    public record ManualEvaluationRequest(List<CriterionScoreInput> criteria,
            String overallNote) {
    }

    /** One submitted criterion score. */
    public record CriterionScoreInput(String id, Integer score, String note) {
    }

    /** Optional explicit penalties attached to a recalculation. */
    public record RecalculateRequest(List<PenaltyInput> penalties) {
    }

    /** One explicit penalty in percent points — reason is mandatory. */
    public record PenaltyInput(String reason, BigDecimal points) {
    }

    /** Recruiter verdict override — reason is mandatory. */
    public record OverrideRequest(String verdict, String reason) {
    }

    // ------------------------------------------------------------------
    // Scoring configuration (job-scoped)
    // ------------------------------------------------------------------

    /** The effective scoring configuration of a job (version 0 = defaults). */
    public record ScoringConfigView(int versionNo, List<SkillWeightView> skillWeights,
            ThresholdsView thresholds, int defaultPoints, List<RubricCriterionView> rubric) {
    }

    /** One configured skill weight. */
    public record SkillWeightView(String skillId, String name, BigDecimal weight) {
    }

    /** Creates the next configuration version (all fields optional). */
    public record ScoringConfigUpdateRequest(List<SkillWeightInput> skillWeights,
            ThresholdsInput thresholds, Integer defaultPoints,
            List<RubricCriterionInput> rubric) {
    }

    /** One skill weight assignment (skill public id). */
    public record SkillWeightInput(String skillId, BigDecimal weight) {
    }

    /** Verdict thresholds in percent. */
    public record ThresholdsInput(BigDecimal hire, BigDecimal maybe) {
    }

    /** One rubric criterion definition. */
    public record RubricCriterionInput(String id, String label, String description,
            Integer maxScore, BigDecimal weight) {
    }

    // ------------------------------------------------------------------
    // Candidate-safe result
    // ------------------------------------------------------------------

    /**
     * What a candidate may see (§31/§36): PENDING until a COMPLETED
     * calculation exists, then the overall percentage and per-skill
     * percentages only. Never verdicts, thresholds, answer keys, hidden
     * tests or reviewer material.
     */
    public record CandidateResultResponse(String status, BigDecimal overallPercent,
            List<CandidateSkillResult> skills) {
    }

    /** One candidate-visible skill outcome. */
    public record CandidateSkillResult(String name, BigDecimal percent) {
    }
}
