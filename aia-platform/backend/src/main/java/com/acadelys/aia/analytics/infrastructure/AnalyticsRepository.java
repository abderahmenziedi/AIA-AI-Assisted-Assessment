package com.acadelys.aia.analytics.infrastructure;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import org.springframework.stereotype.Repository;

/**
 * Aggregation queries of the P11 analytics (portable JPQL only — the same
 * statements run on MySQL and on the H2 test profile). Every query
 * aggregates INSIDE the database; the only row-per-record projections are
 * scalar pairs (timestamps, percents) needed for median/percentile and
 * weekly grouping, never entities.
 *
 * <p>Cohort semantics: all metrics describe the applications CREATED in
 * the requested window ({@code a.createdAt ∈ [from, to)}), optionally
 * narrowed to one job. "Latest row wins" subqueries reuse the P10
 * pattern: the current score result / decision of an application is the
 * row with the highest id — recalculations and historical decisions can
 * never inflate counts.</p>
 */
@Repository
public class AnalyticsRepository {

    /** Latest score result id per application (P10 pattern). */
    private static final String LATEST_SCORE =
            "(SELECT MAX(sr2.id) FROM ScoreResult sr2 WHERE sr2.applicationId = a.id)";
    /** Latest decision id per application (P10 pattern). */
    private static final String LATEST_DECISION =
            "(SELECT MAX(d2.id) FROM ApplicationDecision d2 WHERE d2.applicationId = a.id)";

    private static final String COMPLETED_STATUS =
            "com.acadelys.aia.session.domain.SessionStatus.COMPLETED";
    private static final String EXPIRED_STATUS =
            "com.acadelys.aia.session.domain.SessionStatus.EXPIRED";
    private static final String SCORE_COMPLETED =
            "com.acadelys.aia.scoring.domain.ScoreResultStatus.COMPLETED";
    private static final String SCORE_REVIEW =
            "com.acadelys.aia.scoring.domain.ScoreResultStatus.MANUAL_REVIEW_REQUIRED";

    @PersistenceContext
    private EntityManager entityManager;

    // ------------------------------------------------------------------
    // Overview counts
    // ------------------------------------------------------------------

    /** Whether the organization has ever had any application at all. */
    public boolean hasAnyData(Long orgId) {
        Long count = entityManager.createQuery(
                "SELECT COUNT(a) FROM Application a WHERE a.orgId = :orgId", Long.class)
                .setParameter("orgId", orgId)
                .getSingleResult();
        return count > 0;
    }

    /** Applications created in the window. */
    public long applications(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId),
                orgId, jobId, from, to);
    }

    /** Cohort applications that received at least one invitation. */
    public long invited(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM Invitation i WHERE i.applicationId = a.id)",
                orgId, jobId, from, to);
    }

    /** Cohort applications whose assessment was actually started. */
    public long started(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM AssessmentSession s"
                + " WHERE s.applicationId = a.id AND s.startedAt IS NOT NULL)",
                orgId, jobId, from, to);
    }

    /** Cohort applications with a COMPLETED assessment session. */
    public long completed(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM AssessmentSession s"
                + " WHERE s.applicationId = a.id AND s.status = " + COMPLETED_STATUS + ")",
                orgId, jobId, from, to);
    }

    /** Cohort applications whose assessment expired before completion. */
    public long expired(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM AssessmentSession s"
                + " WHERE s.applicationId = a.id AND s.status = " + EXPIRED_STATUS + ")",
                orgId, jobId, from, to);
    }

    /** Cohort applications with at least one score result (any state). */
    public long evaluated(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM ScoreResult sr WHERE sr.applicationId = a.id)",
                orgId, jobId, from, to);
    }

    /** Cohort applications whose LATEST result awaits manual review. */
    public long manualReviewPending(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM ScoreResult sr WHERE sr.applicationId = a.id"
                + " AND sr.id = " + LATEST_SCORE + " AND sr.status = " + SCORE_REVIEW + ")",
                orgId, jobId, from, to);
    }

    /** Cohort applications with at least one recorded decision. */
    public long decided(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM ApplicationDecision d"
                + " WHERE d.applicationId = a.id)",
                orgId, jobId, from, to);
    }

    // ------------------------------------------------------------------
    // Scores (latest COMPLETED evaluation per application only)
    // ------------------------------------------------------------------

    /** Average of the latest completed evaluation per cohort application. */
    public BigDecimal averageScore(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        TypedQuery<Double> query = entityManager.createQuery(
                "SELECT AVG(sr.totalPercent) FROM ScoreResult sr, Application a"
                        + " WHERE sr.applicationId = a.id AND" + cohort(jobId)
                        + " AND sr.id = " + LATEST_SCORE
                        + " AND sr.status = " + SCORE_COMPLETED
                        + " AND sr.totalPercent IS NOT NULL", Double.class);
        bind(query, orgId, jobId, from, to);
        Double average = query.getSingleResult();
        return average == null ? null
                : BigDecimal.valueOf(average).setScale(2, java.math.RoundingMode.HALF_UP);
    }

    /** Cohort applications whose latest evaluation is fully COMPLETED. */
    public long evaluatedCompleted(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        return count("SELECT COUNT(a) FROM Application a WHERE" + cohort(jobId)
                + " AND EXISTS (SELECT 1 FROM ScoreResult sr WHERE sr.applicationId = a.id"
                + " AND sr.id = " + LATEST_SCORE + " AND sr.status = " + SCORE_COMPLETED + ")",
                orgId, jobId, from, to);
    }

    /**
     * Histogram of latest completed scores — five fixed buckets computed
     * in ONE aggregate row (0–20, 21–40, 41–60, 61–80, 81–100).
     */
    public long[] scoreBuckets(Long orgId, Long jobId, LocalDateTime from, LocalDateTime to) {
        TypedQuery<Object[]> query = entityManager.createQuery(
                "SELECT"
                        + " SUM(CASE WHEN sr.totalPercent <= 20 THEN 1 ELSE 0 END),"
                        + " SUM(CASE WHEN sr.totalPercent > 20 AND sr.totalPercent <= 40"
                        + "   THEN 1 ELSE 0 END),"
                        + " SUM(CASE WHEN sr.totalPercent > 40 AND sr.totalPercent <= 60"
                        + "   THEN 1 ELSE 0 END),"
                        + " SUM(CASE WHEN sr.totalPercent > 60 AND sr.totalPercent <= 80"
                        + "   THEN 1 ELSE 0 END),"
                        + " SUM(CASE WHEN sr.totalPercent > 80 THEN 1 ELSE 0 END)"
                        + " FROM ScoreResult sr, Application a"
                        + " WHERE sr.applicationId = a.id AND" + cohort(jobId)
                        + " AND sr.id = " + LATEST_SCORE
                        + " AND sr.status = " + SCORE_COMPLETED
                        + " AND sr.totalPercent IS NOT NULL", Object[].class);
        bind(query, orgId, jobId, from, to);
        Object[] row = query.getSingleResult();
        long[] buckets = new long[5];
        for (int i = 0; i < 5; i++) {
            buckets[i] = row[i] == null ? 0 : ((Number) row[i]).longValue();
        }
        return buckets;
    }

    /**
     * (calculatedAt, totalPercent) of the latest completed evaluation per
     * cohort application — scalar pairs for the weekly trend, grouped in
     * the service (portable ISO-week grouping is not expressible in JPQL).
     */
    public List<Object[]> scorePoints(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        return list("SELECT sr.createdAt, sr.totalPercent FROM ScoreResult sr, Application a"
                + " WHERE sr.applicationId = a.id AND" + cohort(jobId)
                + " AND sr.id = " + LATEST_SCORE
                + " AND sr.status = " + SCORE_COMPLETED
                + " AND sr.totalPercent IS NOT NULL", orgId, jobId, from, to, null);
    }

    // ------------------------------------------------------------------
    // Decisions (latest decision per application only)
    // ------------------------------------------------------------------

    /** decision → count over the LATEST decision per application. */
    public List<Object[]> decisionDistribution(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        return list("SELECT d.decision, COUNT(d) FROM ApplicationDecision d, Application a"
                + " WHERE d.applicationId = a.id AND" + cohort(jobId)
                + " AND d.id = " + LATEST_DECISION
                + " GROUP BY d.decision", orgId, jobId, from, to, null);
    }

    // ------------------------------------------------------------------
    // Skills (latest completed evaluation per application only)
    // ------------------------------------------------------------------

    /** (slug, name, avg percent, evaluated count) grouped per skill. */
    public List<Object[]> skillAverages(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        return list("SELECT ss.skillSlug, ss.skillName, AVG(ss.percent), COUNT(ss)"
                + " FROM SkillScore ss, ScoreResult sr, Application a"
                + " WHERE ss.scoreResultId = sr.id AND sr.applicationId = a.id"
                + " AND" + cohort(jobId)
                + " AND sr.id = " + LATEST_SCORE
                + " AND sr.status = " + SCORE_COMPLETED
                + " AND ss.percent IS NOT NULL"
                + " GROUP BY ss.skillSlug, ss.skillName"
                + " ORDER BY AVG(ss.percent) DESC", orgId, jobId, from, to, null);
    }

    // ------------------------------------------------------------------
    // Completion time
    // ------------------------------------------------------------------

    /**
     * (startedAt, completedAt) of cohort COMPLETED sessions — scalar
     * pairs; average/median/P90 are computed in the service (SQL
     * percentile functions are not portable to the H2 test profile).
     */
    public List<Object[]> completionTimestamps(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        return list("SELECT s.startedAt, s.completedAt FROM AssessmentSession s, Application a"
                + " WHERE s.applicationId = a.id AND" + cohort(jobId)
                + " AND s.status = " + COMPLETED_STATUS
                + " AND s.startedAt IS NOT NULL AND s.completedAt IS NOT NULL",
                orgId, jobId, from, to, null);
    }

    // ------------------------------------------------------------------
    // Job pipeline steps (job-scoped funnel detail)
    // ------------------------------------------------------------------

    /** (order, title, type, reached, completed) per snapshotted step. */
    public List<Object[]> stepStats(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        return list("SELECT st.stepOrder, st.title, st.type,"
                + " SUM(CASE WHEN st.status <> com.acadelys.aia.session.domain"
                + ".SessionStepStatus.LOCKED THEN 1 ELSE 0 END),"
                + " SUM(CASE WHEN st.status = com.acadelys.aia.session.domain"
                + ".SessionStepStatus.COMPLETED THEN 1 ELSE 0 END)"
                + " FROM SessionStep st, AssessmentSession s, Application a"
                + " WHERE st.sessionId = s.id AND s.applicationId = a.id AND" + cohort(jobId)
                + " GROUP BY st.stepOrder, st.title, st.type"
                + " ORDER BY st.stepOrder ASC", orgId, jobId, from, to, null);
    }

    // ------------------------------------------------------------------
    // Activity (recent persisted events, small bounded queries)
    // ------------------------------------------------------------------

    /** (completedAt, candidate name, job title) of recent completions. */
    public List<Object[]> recentCompletions(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to, int limit) {
        return list("SELECT s.completedAt, c.fullName, j.title"
                + " FROM AssessmentSession s, Application a, Candidate c, Job j"
                + " WHERE s.applicationId = a.id AND c.id = a.candidateId AND j.id = a.jobId"
                + " AND" + cohort(jobId) + " AND s.completedAt IS NOT NULL"
                + " ORDER BY s.completedAt DESC", orgId, jobId, from, to, limit);
    }

    /** (createdAt, candidate name, job title, decision) of recent decisions. */
    public List<Object[]> recentDecisions(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to, int limit) {
        return list("SELECT d.createdAt, c.fullName, j.title, d.decision"
                + " FROM ApplicationDecision d, Application a, Candidate c, Job j"
                + " WHERE d.applicationId = a.id AND c.id = a.candidateId AND j.id = a.jobId"
                + " AND" + cohort(jobId)
                + " ORDER BY d.createdAt DESC", orgId, jobId, from, to, limit);
    }

    /** (sentAt, candidate name, job title) of recent invitations. */
    public List<Object[]> recentInvitations(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to, int limit) {
        return list("SELECT i.sentAt, c.fullName, j.title"
                + " FROM Invitation i, Application a, Candidate c, Job j"
                + " WHERE i.applicationId = a.id AND c.id = a.candidateId AND j.id = a.jobId"
                + " AND" + cohort(jobId) + " AND i.sentAt IS NOT NULL"
                + " ORDER BY i.sentAt DESC", orgId, jobId, from, to, limit);
    }

    /** (createdAt, candidate name, job title, percent) of recent calculations. */
    public List<Object[]> recentScores(Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to, int limit) {
        return list("SELECT sr.createdAt, c.fullName, j.title, sr.totalPercent"
                + " FROM ScoreResult sr, Application a, Candidate c, Job j"
                + " WHERE sr.applicationId = a.id AND c.id = a.candidateId AND j.id = a.jobId"
                + " AND" + cohort(jobId)
                + " ORDER BY sr.createdAt DESC", orgId, jobId, from, to, limit);
    }

    // ------------------------------------------------------------------
    // Job performance table
    // ------------------------------------------------------------------

    /**
     * One row per non-archived job with cohort aggregates resolved by
     * correlated subqueries — organizations have few jobs, so this stays a
     * single small query regardless of how many candidates exist.
     */
    public List<Object[]> jobPerformance(Long orgId, LocalDateTime from, LocalDateTime to) {
        String cohort = " a.orgId = :orgId AND a.jobId = j.id"
                + " AND a.createdAt >= :from AND a.createdAt < :to";
        return entityManager.createQuery(
                "SELECT j,"
                        + " (SELECT COUNT(a) FROM Application a WHERE" + cohort + "),"
                        + " (SELECT COUNT(a) FROM Application a WHERE" + cohort
                        + "  AND EXISTS (SELECT 1 FROM AssessmentSession s"
                        + "   WHERE s.applicationId = a.id AND s.status = "
                        + COMPLETED_STATUS + ")),"
                        + " (SELECT COUNT(a) FROM Application a WHERE" + cohort
                        + "  AND EXISTS (SELECT 1 FROM ScoreResult sr"
                        + "   WHERE sr.applicationId = a.id AND sr.id = " + LATEST_SCORE
                        + "   AND sr.status = " + SCORE_COMPLETED + ")),"
                        + " (SELECT AVG(sr.totalPercent) FROM ScoreResult sr, Application a"
                        + "  WHERE sr.applicationId = a.id AND" + cohort
                        + "  AND sr.id = " + LATEST_SCORE
                        + "  AND sr.status = " + SCORE_COMPLETED
                        + "  AND sr.totalPercent IS NOT NULL),"
                        + " (SELECT COUNT(a) FROM Application a WHERE" + cohort
                        + "  AND EXISTS (SELECT 1 FROM ScoreResult sr"
                        + "   WHERE sr.applicationId = a.id AND sr.id = " + LATEST_SCORE
                        + "   AND sr.status = " + SCORE_REVIEW + ")),"
                        + " (SELECT COUNT(a) FROM Application a WHERE" + cohort
                        + "  AND EXISTS (SELECT 1 FROM ApplicationDecision d"
                        + "   WHERE d.applicationId = a.id AND d.id = " + LATEST_DECISION
                        + "   AND d.decision = com.acadelys.aia.workspace.domain"
                        + ".DecisionType.HIRE)),"
                        + " (SELECT COUNT(a) FROM Application a WHERE" + cohort
                        + "  AND EXISTS (SELECT 1 FROM ApplicationDecision d"
                        + "   WHERE d.applicationId = a.id AND d.id = " + LATEST_DECISION
                        + "   AND d.decision = com.acadelys.aia.workspace.domain"
                        + ".DecisionType.NO_HIRE)),"
                        + " (SELECT MAX(s.lastActivityAt) FROM AssessmentSession s, Application a"
                        + "  WHERE s.applicationId = a.id AND" + cohort + ")"
                        + " FROM Job j WHERE j.orgId = :orgId AND j.archivedAt IS NULL",
                Object[].class)
                .setParameter("orgId", orgId)
                .setParameter("from", from)
                .setParameter("to", to)
                .getResultList();
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** The shared cohort restriction; the job clause only when filtered. */
    private static String cohort(Long jobId) {
        return " a.orgId = :orgId AND a.createdAt >= :from AND a.createdAt < :to"
                + (jobId == null ? "" : " AND a.jobId = :jobId");
    }

    private long count(String jpql, Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        TypedQuery<Long> query = entityManager.createQuery(jpql, Long.class);
        bind(query, orgId, jobId, from, to);
        return query.getSingleResult();
    }

    private List<Object[]> list(String jpql, Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to, Integer limit) {
        TypedQuery<Object[]> query = entityManager.createQuery(jpql, Object[].class);
        bind(query, orgId, jobId, from, to);
        if (limit != null) {
            query.setMaxResults(limit);
        }
        return query.getResultList();
    }

    private static void bind(TypedQuery<?> query, Long orgId, Long jobId, LocalDateTime from,
            LocalDateTime to) {
        query.setParameter("orgId", orgId);
        query.setParameter("from", from);
        query.setParameter("to", to);
        if (jobId != null) {
            query.setParameter("jobId", jobId);
        }
    }
}
