package com.acadelys.aia.workspace.infrastructure;

import com.acadelys.aia.candidate.domain.Application;
import com.acadelys.aia.candidate.domain.ApplicationStatus;
import com.acadelys.aia.candidate.domain.Candidate;
import com.acadelys.aia.scoring.domain.ScoreResultStatus;
import com.acadelys.aia.scoring.domain.Verdict;
import com.acadelys.aia.session.domain.SessionStatus;
import com.acadelys.aia.workspace.domain.DecisionType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/**
 * Server-side search over one job's applications, enriched with the
 * candidate's assessment state, current score and current decision — all
 * resolved inside the database so filtering, sorting and pagination stay
 * correct for any dataset size (P10 §27/§28: no fake client-side
 * filtering). Built on the EntityManager because the dynamic WHERE/ORDER
 * combinations exceed what a derived Spring Data query can express.
 *
 * <p>"Latest row wins" subqueries mirror the invitation pattern of
 * {@code ApplicationRepository.searchByJob}: the current score result and
 * the current decision are the rows with the highest id per application.</p>
 */
@Repository
public class JobApplicationSearchRepository {

    /** One enriched list row (nulls where a stage has not happened yet). */
    public record Row(
            Application application,
            Candidate candidate,
            SessionStatus sessionStatus,
            LocalDateTime sessionCompletedAt,
            LocalDateTime lastActivityAt,
            ScoreResultStatus scoreStatus,
            BigDecimal scorePercent,
            Verdict verdict,
            DecisionType decision) {
    }

    /** Optional filters — null means "not filtered". */
    public record Filters(
            ApplicationStatus status,
            String searchLike,
            String assessment,
            String decision,
            boolean needsReviewOnly,
            BigDecimal minScore,
            BigDecimal maxScore) {
    }

    /** One page of rows plus the total match count. */
    public record SearchResult(List<Row> rows, long total) {
        public SearchResult {
            rows = List.copyOf(rows);
        }
    }

    /** Aggregated metrics of one job's applications. */
    public record Metrics(long applications, long completedAssessments, long manualReviews,
            BigDecimal averageScorePercent, long hired, long rejected) {
    }

    private static final String LATEST_SCORE =
            "(SELECT MAX(sr2.id) FROM ScoreResult sr2 WHERE sr2.applicationId = a.id)";
    private static final String LATEST_DECISION =
            "(SELECT MAX(d2.id) FROM ApplicationDecision d2 WHERE d2.applicationId = a.id)";

    /** Sort keys → ORDER BY select-alias snippets (whitelist). */
    private static final Map<String, String> SORTS = Map.of(
            "createdAt", "a.createdAt",
            "candidateName", "c.fullName",
            "lastActivity", "lastActivityAt",
            "completedAt", "sessionCompletedAt",
            "score", "scorePercent",
            "reviewFirst", "reviewRank");

    @PersistenceContext
    private EntityManager entityManager;

    /** Paged, filtered, sorted, enriched applications of one job. */
    public SearchResult search(Long orgId, Long jobId, Filters filters, String sort,
            boolean ascending, int page, int size) {
        String where = buildWhere(filters);

        String select = """
                SELECT a AS application, c AS candidate,
                  (SELECT s.status FROM AssessmentSession s WHERE s.applicationId = a.id)
                      AS sessionStatus,
                  (SELECT s.completedAt FROM AssessmentSession s WHERE s.applicationId = a.id)
                      AS sessionCompletedAt,
                  (SELECT s.lastActivityAt FROM AssessmentSession s WHERE s.applicationId = a.id)
                      AS lastActivityAt,
                  (SELECT sr.status FROM ScoreResult sr
                     WHERE sr.applicationId = a.id AND sr.id = {latestScore}) AS scoreStatus,
                  (SELECT sr.totalPercent FROM ScoreResult sr
                     WHERE sr.applicationId = a.id AND sr.id = {latestScore}) AS scorePercent,
                  (SELECT sr.verdict FROM ScoreResult sr
                     WHERE sr.applicationId = a.id AND sr.id = {latestScore}) AS verdict,
                  (SELECT d.decision FROM ApplicationDecision d
                     WHERE d.applicationId = a.id AND d.id = {latestDecision}) AS decision,
                  (SELECT CASE WHEN sr.status = com.acadelys.aia.scoring.domain
                          .ScoreResultStatus.MANUAL_REVIEW_REQUIRED THEN 0 ELSE 1 END
                     FROM ScoreResult sr
                     WHERE sr.applicationId = a.id AND sr.id = {latestScore}) AS reviewRank
                """
                .replace("{latestScore}", LATEST_SCORE)
                .replace("{latestDecision}", LATEST_DECISION)
                + " FROM Application a JOIN Candidate c ON c.id = a.candidateId "
                + where
                + orderBy(sort, ascending);

        TypedQuery<Object[]> query = entityManager.createQuery(select, Object[].class);
        bind(query, orgId, jobId, filters);
        query.setFirstResult(Math.max(page, 0) * size);
        query.setMaxResults(size);
        List<Row> rows = query.getResultList().stream().map(JobApplicationSearchRepository::toRow)
                .toList();

        TypedQuery<Long> count = entityManager.createQuery(
                "SELECT COUNT(a) FROM Application a JOIN Candidate c ON c.id = a.candidateId "
                        + where, Long.class);
        bind(count, orgId, jobId, filters);
        return new SearchResult(rows, count.getSingleResult());
    }

    /** Real aggregate metrics of one job (each number is a plain count). */
    public Metrics metrics(Long orgId, Long jobId) {
        long applications = single(Long.class,
                "SELECT COUNT(a) FROM Application a WHERE a.orgId = :orgId AND a.jobId = :jobId",
                orgId, jobId);
        long completed = single(Long.class, """
                SELECT COUNT(s) FROM AssessmentSession s, Application a
                WHERE a.id = s.applicationId AND a.orgId = :orgId AND a.jobId = :jobId
                  AND s.status = com.acadelys.aia.session.domain.SessionStatus.COMPLETED
                """, orgId, jobId);
        long manualReviews = single(Long.class, """
                SELECT COUNT(sr) FROM ScoreResult sr, Application a
                WHERE a.id = sr.applicationId AND a.orgId = :orgId AND a.jobId = :jobId
                  AND sr.id = (SELECT MAX(sr2.id) FROM ScoreResult sr2
                               WHERE sr2.applicationId = a.id)
                  AND sr.status = com.acadelys.aia.scoring.domain
                      .ScoreResultStatus.MANUAL_REVIEW_REQUIRED
                """, orgId, jobId);
        // Hibernate types AVG as Double; convert once for the API shape.
        Double averageScore = single(Double.class, """
                SELECT AVG(sr.totalPercent) FROM ScoreResult sr, Application a
                WHERE a.id = sr.applicationId AND a.orgId = :orgId AND a.jobId = :jobId
                  AND sr.id = (SELECT MAX(sr2.id) FROM ScoreResult sr2
                               WHERE sr2.applicationId = a.id)
                  AND sr.totalPercent IS NOT NULL
                """, orgId, jobId);
        long hired = decisionCount(orgId, jobId, DecisionType.HIRE);
        long rejected = decisionCount(orgId, jobId, DecisionType.NO_HIRE);
        return new Metrics(applications, completed, manualReviews,
                averageScore == null ? null
                        : BigDecimal.valueOf(averageScore).setScale(2,
                                java.math.RoundingMode.HALF_UP),
                hired, rejected);
    }

    private long decisionCount(Long orgId, Long jobId, DecisionType decision) {
        return entityManager.createQuery("""
                SELECT COUNT(d) FROM ApplicationDecision d, Application a
                WHERE a.id = d.applicationId AND a.orgId = :orgId AND a.jobId = :jobId
                  AND d.id = (SELECT MAX(d2.id) FROM ApplicationDecision d2
                              WHERE d2.applicationId = a.id)
                  AND d.decision = :decision
                """, Long.class)
                .setParameter("orgId", orgId)
                .setParameter("jobId", jobId)
                .setParameter("decision", decision)
                .getSingleResult();
    }

    private <T> T single(Class<T> type, String jpql, Long orgId, Long jobId) {
        return entityManager.createQuery(jpql, type)
                .setParameter("orgId", orgId)
                .setParameter("jobId", jobId)
                .getSingleResult();
    }

    // ------------------------------------------------------------------
    // Query assembly
    // ------------------------------------------------------------------

    private static String buildWhere(Filters filters) {
        StringBuilder where = new StringBuilder(" WHERE a.orgId = :orgId AND a.jobId = :jobId");
        if (filters.status() != null) {
            where.append(" AND a.status = :status");
        }
        if (filters.searchLike() != null) {
            where.append(" AND (LOWER(c.fullName) LIKE :search OR c.email LIKE :search)");
        }
        if (filters.assessment() != null) {
            if ("NONE".equals(filters.assessment())) {
                where.append(" AND NOT EXISTS (SELECT 1 FROM AssessmentSession s0"
                        + " WHERE s0.applicationId = a.id)");
            } else {
                where.append(" AND EXISTS (SELECT 1 FROM AssessmentSession s0"
                        + " WHERE s0.applicationId = a.id AND s0.status = :assessmentStatus)");
            }
        }
        if (filters.decision() != null) {
            if ("NONE".equals(filters.decision())) {
                where.append(" AND NOT EXISTS (SELECT 1 FROM ApplicationDecision d0"
                        + " WHERE d0.applicationId = a.id)");
            } else {
                where.append(" AND EXISTS (SELECT 1 FROM ApplicationDecision d0"
                        + " WHERE d0.applicationId = a.id AND d0.id = " + LATEST_DECISION
                        + " AND d0.decision = :decisionFilter)");
            }
        }
        if (filters.needsReviewOnly()) {
            where.append(" AND EXISTS (SELECT 1 FROM ScoreResult sr0"
                    + " WHERE sr0.applicationId = a.id AND sr0.id = " + LATEST_SCORE
                    + " AND sr0.status = com.acadelys.aia.scoring.domain"
                    + ".ScoreResultStatus.MANUAL_REVIEW_REQUIRED)");
        }
        if (filters.minScore() != null) {
            where.append(" AND EXISTS (SELECT 1 FROM ScoreResult sr1"
                    + " WHERE sr1.applicationId = a.id AND sr1.id = " + LATEST_SCORE
                    + " AND sr1.totalPercent >= :minScore)");
        }
        if (filters.maxScore() != null) {
            where.append(" AND EXISTS (SELECT 1 FROM ScoreResult sr3"
                    + " WHERE sr3.applicationId = a.id AND sr3.id = " + LATEST_SCORE
                    + " AND sr3.totalPercent <= :maxScore)");
        }
        return where.toString();
    }

    private static String orderBy(String sort, boolean ascending) {
        String key = SORTS.getOrDefault(sort, "a.createdAt");
        String direction = ascending ? "ASC" : "DESC";
        // Review-first is a fixed-priority sort: reviewable rows on top,
        // most recent activity next. NULLS LAST keeps not-yet-assessed
        // rows at the bottom of score/activity sorts.
        if ("reviewRank".equals(key)) {
            return " ORDER BY reviewRank ASC NULLS LAST, lastActivityAt DESC NULLS LAST,"
                    + " a.id DESC";
        }
        String nulls = "a.createdAt".equals(key) || "c.fullName".equals(key)
                ? "" : " NULLS LAST";
        return " ORDER BY " + key + " " + direction + nulls + ", a.id DESC";
    }

    private static void bind(TypedQuery<?> query, Long orgId, Long jobId, Filters filters) {
        Map<String, Object> params = new HashMap<>();
        params.put("orgId", orgId);
        params.put("jobId", jobId);
        if (filters.status() != null) {
            params.put("status", filters.status());
        }
        if (filters.searchLike() != null) {
            params.put("search", filters.searchLike());
        }
        if (filters.assessment() != null && !"NONE".equals(filters.assessment())) {
            params.put("assessmentStatus", SessionStatus.valueOf(filters.assessment()));
        }
        if (filters.decision() != null && !"NONE".equals(filters.decision())) {
            params.put("decisionFilter", DecisionType.valueOf(filters.decision()));
        }
        if (filters.minScore() != null) {
            params.put("minScore", filters.minScore());
        }
        if (filters.maxScore() != null) {
            params.put("maxScore", filters.maxScore());
        }
        params.forEach(query::setParameter);
    }

    private static Row toRow(Object[] tuple) {
        return new Row(
                (Application) tuple[0],
                (Candidate) tuple[1],
                (SessionStatus) tuple[2],
                (LocalDateTime) tuple[3],
                (LocalDateTime) tuple[4],
                (ScoreResultStatus) tuple[5],
                (BigDecimal) tuple[6],
                (Verdict) tuple[7],
                (DecisionType) tuple[8]);
    }
}
