package com.acadelys.aia.analytics.api.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Analytics API shapes (P11). Every number in these records is produced by
 * a documented formula in {@code AnalyticsQueryService} — nothing is
 * estimated, forecast or fabricated. Nullable fields mean "no data", never
 * a silent zero. Database entities are never exposed.
 */
public final class AnalyticsDtos {

    private AnalyticsDtos() {
    }

    /** Resolved reporting window (inclusive calendar dates, backend clock). */
    public record Period(LocalDate from, LocalDate to) {
    }

    /**
     * Raw values of the immediately preceding period of the same length —
     * the client derives trends only when the baseline is meaningful.
     */
    public record Comparison(long applications, long completed, BigDecimal averageScore) {
    }

    /** Average / median / P90 duration of completed assessments, seconds. */
    public record CompletionTime(long completedCount, Long averageSeconds, Long medianSeconds,
            Long p90Seconds) {
    }

    /**
     * The KPI overview. Counts are cohort-based: they describe the
     * applications CREATED in the period (see formula documentation).
     * Rate and average fields are null when their denominator is zero.
     */
    public record Overview(
            Period period,
            boolean hasAnyData,
            long applications,
            long invited,
            long started,
            long completed,
            long expired,
            long evaluated,
            long manualReviewPending,
            long decided,
            BigDecimal completionRate,
            BigDecimal evaluationRate,
            BigDecimal decisionRate,
            BigDecimal averageScore,
            CompletionTime completionTime,
            Comparison previousPeriod) {
    }

    /** One funnel stage with its conversion from the previous stage. */
    public record FunnelStage(String key, String label, long count,
            BigDecimal conversionPercent) {
    }

    /** Per-snapshot-step completion of a job's real pipeline. */
    public record StepStat(int order, String title, String type, long reached, long completed) {
    }

    /** The hiring funnel; {@code steps} only for job-scoped requests. */
    public record Funnel(Period period, List<FunnelStage> stages, List<StepStat> steps) {
        public Funnel {
            stages = List.copyOf(stages);
            steps = steps == null ? null : List.copyOf(steps);
        }
    }

    /** One score histogram bucket (bounds in percent, inclusive). */
    public record Bucket(String label, int fromInclusive, int toInclusive, long count) {
    }

    /** One weekly average-score point (ISO week starting Monday). */
    public record TrendPoint(LocalDate weekStart, BigDecimal averageScore, long count) {
    }

    /** Score analytics over the latest completed evaluation per application. */
    public record ScoreAnalytics(Period period, long evaluatedApplications,
            BigDecimal averageScore, List<Bucket> buckets, List<TrendPoint> trend) {
        public ScoreAnalytics {
            buckets = List.copyOf(buckets);
            trend = List.copyOf(trend);
        }
    }

    /** Decision distribution over the LATEST decision per application. */
    public record DecisionAnalytics(Period period, long decided, long hire, long maybe,
            long noHire, BigDecimal hireRate, BigDecimal noHireRate, BigDecimal decisionRate) {
    }

    /** One skill's aggregated performance (evaluated evidence only). */
    public record SkillRow(String slug, String name, BigDecimal averagePercent,
            long evaluatedCount) {
    }

    /** Skill analytics; rows sorted by average descending. */
    public record SkillAnalytics(Period period, List<SkillRow> skills) {
        public SkillAnalytics {
            skills = List.copyOf(skills);
        }
    }

    /** One recent-activity entry derived from a persisted record. */
    public record ActivityItem(LocalDateTime at, String type, String candidateName,
            String jobTitle, String detail) {
    }

    /** One row of the job performance table. */
    public record JobPerformanceRow(
            String id,
            String title,
            String status,
            long applications,
            long completed,
            BigDecimal completionRate,
            long evaluated,
            BigDecimal averageScore,
            long manualReviews,
            long hired,
            long rejected,
            LocalDateTime lastActivityAt) {
    }
}
