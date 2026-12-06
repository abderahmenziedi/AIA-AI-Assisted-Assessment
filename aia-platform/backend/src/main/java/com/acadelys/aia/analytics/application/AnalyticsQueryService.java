package com.acadelys.aia.analytics.application;

import com.acadelys.aia.analytics.api.dto.AnalyticsDtos;
import com.acadelys.aia.analytics.infrastructure.AnalyticsRepository;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.job.application.JobService;
import com.acadelys.aia.job.domain.Job;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The single home of every P11 analytics formula (P11 §41/§43). All
 * metrics are cohort-based — they describe the applications CREATED in
 * the selected window — and every rate documents its denominator:
 *
 * <ul>
 *   <li>applications = applications created in [from, to]</li>
 *   <li>invited      = cohort applications with ≥1 invitation</li>
 *   <li>started      = cohort applications whose session has startedAt</li>
 *   <li>completed    = cohort applications with a COMPLETED session</li>
 *   <li>evaluated    = cohort applications with ≥1 score result</li>
 *   <li>decided      = cohort applications with ≥1 recorded decision</li>
 *   <li>completion rate = completed / started</li>
 *   <li>evaluation rate = evaluated / completed</li>
 *   <li>decision rate   = decided / completed</li>
 *   <li>average score   = AVG(totalPercent) of the LATEST COMPLETED
 *       evaluation per application (recalculations never double-count;
 *       partial manual-review totals are excluded)</li>
 *   <li>hire / no-hire rate = latest HIRE (NO_HIRE) decisions / decided</li>
 * </ul>
 *
 * <p>Timezone: timestamps are stored and compared in the backend clock
 * (UTC in the Docker deployment). A date range [from, to] covers
 * {@code from 00:00:00} inclusive to {@code to + 1 day 00:00:00}
 * exclusive in that clock.</p>
 *
 * <p>Every rate is {@code null} when its denominator is zero — the API
 * never fabricates a 0% out of no data.</p>
 */
@Service
public class AnalyticsQueryService {

    private static final int MAX_RANGE_DAYS = 400;
    private static final int DEFAULT_RANGE_DAYS = 30;
    private static final int ACTIVITY_LIMIT = 15;
    private static final Set<String> JOB_SORTS =
            Set.of("applications", "completion", "score", "hires", "recent");

    private final AnalyticsRepository repository;
    private final JobService jobService;
    private final CurrentContext currentContext;

    public AnalyticsQueryService(AnalyticsRepository repository, JobService jobService,
            CurrentContext currentContext) {
        this.repository = repository;
        this.jobService = jobService;
        this.currentContext = currentContext;
    }

    // ------------------------------------------------------------------
    // Overview
    // ------------------------------------------------------------------

    /** KPI overview of the window, with the previous period as baseline. */
    @Transactional(readOnly = true)
    public AnalyticsDtos.Overview overview(String jobPublicId, LocalDate from, LocalDate to) {
        Scope scope = resolve(jobPublicId, from, to);
        long applications = repository.applications(scope.orgId, scope.jobId, scope.from,
                scope.to);
        long invited = repository.invited(scope.orgId, scope.jobId, scope.from, scope.to);
        long started = repository.started(scope.orgId, scope.jobId, scope.from, scope.to);
        long completed = repository.completed(scope.orgId, scope.jobId, scope.from, scope.to);
        long expired = repository.expired(scope.orgId, scope.jobId, scope.from, scope.to);
        long evaluated = repository.evaluated(scope.orgId, scope.jobId, scope.from, scope.to);
        long reviewPending = repository.manualReviewPending(scope.orgId, scope.jobId, scope.from,
                scope.to);
        long decided = repository.decided(scope.orgId, scope.jobId, scope.from, scope.to);
        BigDecimal averageScore = repository.averageScore(scope.orgId, scope.jobId, scope.from,
                scope.to);

        // Previous period: same length, immediately before, no overlap.
        long days = scope.period.to().toEpochDay() - scope.period.from().toEpochDay() + 1;
        LocalDateTime previousFrom = scope.from.minusDays(days);
        AnalyticsDtos.Comparison previous = new AnalyticsDtos.Comparison(
                repository.applications(scope.orgId, scope.jobId, previousFrom, scope.from),
                repository.completed(scope.orgId, scope.jobId, previousFrom, scope.from),
                repository.averageScore(scope.orgId, scope.jobId, previousFrom, scope.from));

        return new AnalyticsDtos.Overview(
                scope.period,
                repository.hasAnyData(scope.orgId),
                applications, invited, started, completed, expired, evaluated,
                reviewPending, decided,
                rate(completed, started),
                rate(evaluated, completed),
                rate(decided, completed),
                averageScore,
                completionTime(scope),
                previous);
    }

    /**
     * Average / median / P90 of {@code completedAt - startedAt} over the
     * cohort's COMPLETED sessions (nearest-rank percentile method).
     * READY/IN_PROGRESS/EXPIRED sessions are excluded — an unfinished
     * duration is not a completion time.
     */
    private AnalyticsDtos.CompletionTime completionTime(Scope scope) {
        List<Object[]> rows = repository.completionTimestamps(scope.orgId, scope.jobId,
                scope.from, scope.to);
        if (rows.isEmpty()) {
            return new AnalyticsDtos.CompletionTime(0, null, null, null);
        }
        List<Long> seconds = new ArrayList<>(rows.size());
        for (Object[] row : rows) {
            seconds.add(Duration.between((LocalDateTime) row[0], (LocalDateTime) row[1])
                    .getSeconds());
        }
        seconds.sort(Comparator.naturalOrder());
        long sum = seconds.stream().mapToLong(Long::longValue).sum();
        return new AnalyticsDtos.CompletionTime(
                seconds.size(),
                sum / seconds.size(),
                nearestRank(seconds, 0.50),
                nearestRank(seconds, 0.90));
    }

    private static long nearestRank(List<Long> sorted, double percentile) {
        int rank = (int) Math.ceil(percentile * sorted.size());
        return sorted.get(Math.max(rank, 1) - 1);
    }

    // ------------------------------------------------------------------
    // Funnel
    // ------------------------------------------------------------------

    /**
     * The hiring funnel. Stage conversion = stage count / previous stage
     * count (null when the previous stage is empty). For a job-scoped
     * request the response additionally carries the REAL snapshotted
     * pipeline steps with reached/completed counts.
     */
    @Transactional(readOnly = true)
    public AnalyticsDtos.Funnel funnel(String jobPublicId, LocalDate from, LocalDate to) {
        Scope scope = resolve(jobPublicId, from, to);
        long[] counts = {
                repository.applications(scope.orgId, scope.jobId, scope.from, scope.to),
                repository.invited(scope.orgId, scope.jobId, scope.from, scope.to),
                repository.started(scope.orgId, scope.jobId, scope.from, scope.to),
                repository.completed(scope.orgId, scope.jobId, scope.from, scope.to),
                repository.evaluated(scope.orgId, scope.jobId, scope.from, scope.to),
                repository.decided(scope.orgId, scope.jobId, scope.from, scope.to)};
        String[][] labels = {
                {"applications", "Applications"},
                {"invited", "Invited"},
                {"started", "Started"},
                {"completed", "Completed"},
                {"evaluated", "Evaluated"},
                {"decided", "Decided"}};
        List<AnalyticsDtos.FunnelStage> stages = new ArrayList<>();
        for (int i = 0; i < counts.length; i++) {
            BigDecimal conversion = i == 0 ? null : rate(counts[i], counts[i - 1]);
            stages.add(new AnalyticsDtos.FunnelStage(labels[i][0], labels[i][1], counts[i],
                    conversion));
        }
        List<AnalyticsDtos.StepStat> steps = null;
        if (scope.jobId != null) {
            steps = repository.stepStats(scope.orgId, scope.jobId, scope.from, scope.to).stream()
                    .map(row -> new AnalyticsDtos.StepStat(
                            ((Number) row[0]).intValue(),
                            (String) row[1],
                            (String) row[2],
                            row[3] == null ? 0 : ((Number) row[3]).longValue(),
                            row[4] == null ? 0 : ((Number) row[4]).longValue()))
                    .toList();
        }
        return new AnalyticsDtos.Funnel(scope.period, stages, steps);
    }

    // ------------------------------------------------------------------
    // Scores
    // ------------------------------------------------------------------

    /** Distribution, average and weekly trend of latest completed scores. */
    @Transactional(readOnly = true)
    public AnalyticsDtos.ScoreAnalytics scores(String jobPublicId, LocalDate from, LocalDate to) {
        Scope scope = resolve(jobPublicId, from, to);
        long evaluated = repository.evaluatedCompleted(scope.orgId, scope.jobId, scope.from,
                scope.to);
        BigDecimal average = repository.averageScore(scope.orgId, scope.jobId, scope.from,
                scope.to);
        long[] counts = repository.scoreBuckets(scope.orgId, scope.jobId, scope.from, scope.to);
        List<AnalyticsDtos.Bucket> buckets = List.of(
                new AnalyticsDtos.Bucket("0–20", 0, 20, counts[0]),
                new AnalyticsDtos.Bucket("21–40", 21, 40, counts[1]),
                new AnalyticsDtos.Bucket("41–60", 41, 60, counts[2]),
                new AnalyticsDtos.Bucket("61–80", 61, 80, counts[3]),
                new AnalyticsDtos.Bucket("81–100", 81, 100, counts[4]));
        return new AnalyticsDtos.ScoreAnalytics(scope.period, evaluated, average, buckets,
                trend(scope));
    }

    /**
     * Weekly averages (ISO weeks starting Monday) of the latest completed
     * evaluation per application, keyed by the calculation timestamp. The
     * client only renders a trend when ≥ 2 weeks carry data.
     */
    private List<AnalyticsDtos.TrendPoint> trend(Scope scope) {
        Map<LocalDate, List<BigDecimal>> byWeek = new LinkedHashMap<>();
        for (Object[] row : repository.scorePoints(scope.orgId, scope.jobId, scope.from,
                scope.to)) {
            LocalDate week = ((LocalDateTime) row[0]).toLocalDate()
                    .with(DayOfWeek.MONDAY);
            byWeek.computeIfAbsent(week, key -> new ArrayList<>())
                    .add((BigDecimal) row[1]);
        }
        return byWeek.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> {
                    BigDecimal sum = entry.getValue().stream()
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    BigDecimal average = sum.divide(
                            BigDecimal.valueOf(entry.getValue().size()), 2,
                            RoundingMode.HALF_UP);
                    return new AnalyticsDtos.TrendPoint(entry.getKey(), average,
                            entry.getValue().size());
                })
                .toList();
    }

    // ------------------------------------------------------------------
    // Decisions
    // ------------------------------------------------------------------

    /** Latest-decision distribution and its documented rates. */
    @Transactional(readOnly = true)
    public AnalyticsDtos.DecisionAnalytics decisions(String jobPublicId, LocalDate from,
            LocalDate to) {
        Scope scope = resolve(jobPublicId, from, to);
        long hire = 0;
        long maybe = 0;
        long noHire = 0;
        for (Object[] row : repository.decisionDistribution(scope.orgId, scope.jobId, scope.from,
                scope.to)) {
            long count = ((Number) row[1]).longValue();
            switch (String.valueOf(row[0])) {
                case "HIRE" -> hire = count;
                case "MAYBE" -> maybe = count;
                case "NO_HIRE" -> noHire = count;
                default -> throw new IllegalStateException("Unknown decision " + row[0]);
            }
        }
        long decided = hire + maybe + noHire;
        long completed = repository.completed(scope.orgId, scope.jobId, scope.from, scope.to);
        return new AnalyticsDtos.DecisionAnalytics(scope.period, decided, hire, maybe, noHire,
                rate(hire, decided), rate(noHire, decided), rate(decided, completed));
    }

    // ------------------------------------------------------------------
    // Skills
    // ------------------------------------------------------------------

    /**
     * Per-skill averages over evaluated evidence only — a skill whose
     * evidence is still pending review contributes NOTHING (never zero).
     */
    @Transactional(readOnly = true)
    public AnalyticsDtos.SkillAnalytics skills(String jobPublicId, LocalDate from, LocalDate to) {
        Scope scope = resolve(jobPublicId, from, to);
        List<AnalyticsDtos.SkillRow> rows = repository.skillAverages(scope.orgId, scope.jobId,
                scope.from, scope.to).stream()
                .map(row -> new AnalyticsDtos.SkillRow(
                        (String) row[0],
                        (String) row[1],
                        row[2] == null ? null
                                : BigDecimal.valueOf(((Number) row[2]).doubleValue())
                                        .setScale(2, RoundingMode.HALF_UP),
                        ((Number) row[3]).longValue()))
                .toList();
        return new AnalyticsDtos.SkillAnalytics(scope.period, rows);
    }

    // ------------------------------------------------------------------
    // Activity
    // ------------------------------------------------------------------

    /** Recent persisted events of the window, newest first. */
    @Transactional(readOnly = true)
    public List<AnalyticsDtos.ActivityItem> activity(String jobPublicId, LocalDate from,
            LocalDate to) {
        Scope scope = resolve(jobPublicId, from, to);
        List<AnalyticsDtos.ActivityItem> items = new ArrayList<>();
        for (Object[] row : repository.recentCompletions(scope.orgId, scope.jobId, scope.from,
                scope.to, ACTIVITY_LIMIT)) {
            items.add(new AnalyticsDtos.ActivityItem((LocalDateTime) row[0],
                    "ASSESSMENT_COMPLETED", (String) row[1], (String) row[2],
                    "Assessment completed"));
        }
        for (Object[] row : repository.recentDecisions(scope.orgId, scope.jobId, scope.from,
                scope.to, ACTIVITY_LIMIT)) {
            items.add(new AnalyticsDtos.ActivityItem((LocalDateTime) row[0], "DECISION_MADE",
                    (String) row[1], (String) row[2],
                    "Decision: " + row[3]));
        }
        for (Object[] row : repository.recentInvitations(scope.orgId, scope.jobId, scope.from,
                scope.to, ACTIVITY_LIMIT)) {
            items.add(new AnalyticsDtos.ActivityItem((LocalDateTime) row[0], "INVITATION_SENT",
                    (String) row[1], (String) row[2], "Invitation sent"));
        }
        for (Object[] row : repository.recentScores(scope.orgId, scope.jobId, scope.from,
                scope.to, ACTIVITY_LIMIT)) {
            String detail = row[3] == null ? "Score calculated"
                    : "Score calculated — " + row[3] + "%";
            items.add(new AnalyticsDtos.ActivityItem((LocalDateTime) row[0], "SCORE_CALCULATED",
                    (String) row[1], (String) row[2], detail));
        }
        return items.stream()
                .sorted(Comparator.comparing(AnalyticsDtos.ActivityItem::at).reversed())
                .limit(ACTIVITY_LIMIT)
                .toList();
    }

    // ------------------------------------------------------------------
    // Job performance
    // ------------------------------------------------------------------

    /** The per-job performance table, sorted server-side. */
    @Transactional(readOnly = true)
    public List<AnalyticsDtos.JobPerformanceRow> jobs(LocalDate from, LocalDate to, String sort,
            String direction) {
        Scope scope = resolve(null, from, to);
        String key = JOB_SORTS.contains(sort) ? sort : "applications";
        boolean ascending = "asc".equalsIgnoreCase(direction);

        List<AnalyticsDtos.JobPerformanceRow> rows = repository.jobPerformance(scope.orgId,
                scope.from, scope.to).stream()
                .map(AnalyticsQueryService::toJobRow)
                .toList();

        Comparator<AnalyticsDtos.JobPerformanceRow> comparator = switch (key) {
            case "completion" -> Comparator.comparing(
                    AnalyticsDtos.JobPerformanceRow::completionRate,
                    Comparator.nullsFirst(Comparator.naturalOrder()));
            case "score" -> Comparator.comparing(
                    AnalyticsDtos.JobPerformanceRow::averageScore,
                    Comparator.nullsFirst(Comparator.naturalOrder()));
            case "hires" -> Comparator.comparingLong(AnalyticsDtos.JobPerformanceRow::hired);
            case "recent" -> Comparator.comparing(
                    AnalyticsDtos.JobPerformanceRow::lastActivityAt,
                    Comparator.nullsFirst(Comparator.naturalOrder()));
            default -> Comparator.comparingLong(AnalyticsDtos.JobPerformanceRow::applications);
        };
        if (!ascending) {
            comparator = comparator.reversed();
        }
        return rows.stream()
                .sorted(comparator.thenComparing(AnalyticsDtos.JobPerformanceRow::title))
                .toList();
    }

    private static AnalyticsDtos.JobPerformanceRow toJobRow(Object[] row) {
        Job job = (Job) row[0];
        long applications = ((Number) row[1]).longValue();
        long completed = ((Number) row[2]).longValue();
        long evaluated = ((Number) row[3]).longValue();
        Double average = (Double) row[4];
        return new AnalyticsDtos.JobPerformanceRow(
                job.getPublicId(),
                job.getTitle(),
                job.getStatus().name(),
                applications,
                completed,
                rate(completed, applications),
                evaluated,
                average == null ? null
                        : BigDecimal.valueOf(average).setScale(2, RoundingMode.HALF_UP),
                ((Number) row[5]).longValue(),
                ((Number) row[6]).longValue(),
                ((Number) row[7]).longValue(),
                (LocalDateTime) row[8]);
    }

    // ------------------------------------------------------------------
    // Scope resolution
    // ------------------------------------------------------------------

    private Scope resolve(String jobPublicId, LocalDate from, LocalDate to) {
        Long orgId = currentContext.requireOrganization().orgId();
        LocalDate today = LocalDate.now();
        LocalDate effectiveTo = to == null ? today : to;
        LocalDate effectiveFrom = from == null
                ? effectiveTo.minusDays(DEFAULT_RANGE_DAYS - 1L) : from;
        if (effectiveFrom.isAfter(effectiveTo)) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "The start of the period must not be after its end.");
        }
        if (effectiveTo.toEpochDay() - effectiveFrom.toEpochDay() > MAX_RANGE_DAYS) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ErrorCodes.VALIDATION_ERROR,
                    "The period must not exceed " + MAX_RANGE_DAYS + " days.");
        }
        Long jobId = null;
        if (jobPublicId != null && !jobPublicId.isBlank()) {
            // Tenant-safe: a foreign or unknown job id is a plain 404.
            jobId = jobService.requireJob(jobPublicId).getId();
        }
        return new Scope(orgId, jobId, new AnalyticsDtos.Period(effectiveFrom, effectiveTo),
                effectiveFrom.atStartOfDay(), effectiveTo.plusDays(1).atStartOfDay());
    }

    /** percent = numerator / denominator * 100, null when undefined. */
    private static BigDecimal rate(long numerator, long denominator) {
        if (denominator == 0) {
            return null;
        }
        return BigDecimal.valueOf(numerator)
                .multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(denominator), 2, RoundingMode.HALF_UP);
    }

    private record Scope(Long orgId, Long jobId, AnalyticsDtos.Period period, LocalDateTime from,
            LocalDateTime to) {
    }
}
