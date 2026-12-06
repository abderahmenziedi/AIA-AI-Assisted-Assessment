package com.acadelys.aia.integrity.api;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

/** Integrity API payloads. */
public final class IntegrityDtos {

    private IntegrityDtos() {
    }

    /** Candidate-runtime signal submission (batch of events). */
    public record SignalBatch(List<SignalItem> signals) {
    }

    public record SignalItem(String type, Long stepOrder, Long elapsedSec) {
    }

    /** Integrity status visible to the candidate runtime (no rule internals). */
    public record CandidateIntegrityStatus(boolean monitoringActive) {
    }

    /** One recruiter-facing alert. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AlertView(
            String id,
            String sessionId,
            String ruleType,
            String severity,
            String status,
            int count,
            Instant createdAt,
            Instant resolvedAt,
            String resolutionNotes) {
    }

    /** Per-session integrity summary for the application workspace. */
    public record SessionIntegrityView(
            String sessionId,
            long openAlerts,
            long dismissedAlerts,
            long confirmedAlerts,
            int riskLevel,
            List<AlertView> alerts) {
    }

    /** Recruiter-configurable rule. */
    public record RuleView(
            String id,
            String ruleType,
            boolean enabled,
            int thresholdValue,
            String severity,
            String description) {
    }

    /** Request to resolve an alert (DISMISSED or CONFIRMED). */
    public record AlertResolutionRequest(String decision, String notes) {
    }

    public record RuleUpdate(boolean enabled, Integer thresholdValue) {
    }
}
