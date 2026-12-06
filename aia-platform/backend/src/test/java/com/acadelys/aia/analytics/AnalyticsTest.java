package com.acadelys.aia.analytics;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.candidate.CandidateTestSupport;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.session.SessionTestSupport;
import com.acadelys.aia.session.SessionTestSupport.Scenario;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end analytics tests (P11 §50): cohort formulas, latest-score and
 * latest-decision selection (no double counting), skill aggregation,
 * manual-review metrics, date/job filtering, the job performance table,
 * empty datasets, RBAC, tenant isolation and the no-audit-on-GET rule.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AnalyticsTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    // ------------------------------------------------------------------
    // Overview + funnel formulas
    // ------------------------------------------------------------------

    @Test
    void overviewAndFunnelUseHonestCohortFormulas() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);

        // Candidate A: completed + scored (66.67) + decided HIRE.
        completeSession(scenario, "o1", "o2", "Dependency injection");
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score", Map.of()), 201);
        body(post(scenario.tenant(), applicationUrl(scenario) + "/decision",
                Map.of("decision", "HIRE", "reason", "strong")), 201);

        // Candidate B: invited, never started.
        JsonNode applicationB = CandidateTestSupport.addCandidate(mockMvc, scenario.tenant(),
                scenario.jobId(), "an-b@example.com", "Beta Waiting");
        CandidateTestSupport.invite(mockMvc, scenario.tenant(),
                applicationB.get("id").asText(), 7);

        JsonNode overview = body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")),
                200);
        assertThat(overview.get("hasAnyData").asBoolean()).isTrue();
        assertThat(overview.get("applications").asLong()).isEqualTo(2);
        assertThat(overview.get("invited").asLong()).isEqualTo(2);
        assertThat(overview.get("started").asLong()).isEqualTo(1);
        assertThat(overview.get("completed").asLong()).isEqualTo(1);
        assertThat(overview.get("expired").asLong()).isZero();
        assertThat(overview.get("evaluated").asLong()).isEqualTo(1);
        assertThat(overview.get("manualReviewPending").asLong()).isZero();
        assertThat(overview.get("decided").asLong()).isEqualTo(1);
        // completed / started, evaluated / completed, decided / completed.
        assertThat(overview.get("completionRate").asDouble()).isEqualTo(100.0);
        assertThat(overview.get("evaluationRate").asDouble()).isEqualTo(100.0);
        assertThat(overview.get("decisionRate").asDouble()).isEqualTo(100.0);
        assertThat(overview.get("averageScore").asDouble()).isEqualTo(66.67);
        // Completion time comes from real timestamps of the ONE completion.
        assertThat(overview.get("completionTime").get("completedCount").asLong()).isEqualTo(1);
        assertThat(overview.get("completionTime").get("medianSeconds").isNull()).isFalse();
        // Previous period exists as raw baseline values (empty here).
        assertThat(overview.get("previousPeriod").get("applications").asLong()).isZero();
        assertThat(overview.get("previousPeriod").get("averageScore").isNull()).isTrue();

        JsonNode funnel = body(getJson(scenario.tenant(), analyticsUrl(scenario, "funnel")), 200);
        JsonNode stages = funnel.get("stages");
        assertThat(stages).hasSize(6);
        assertThat(stages.get(0).get("key").asText()).isEqualTo("applications");
        assertThat(stages.get(0).get("count").asLong()).isEqualTo(2);
        assertThat(stages.get(0).get("conversionPercent").isNull()).isTrue();
        assertThat(stages.get(2).get("key").asText()).isEqualTo("started");
        assertThat(stages.get(2).get("conversionPercent").asDouble()).isEqualTo(50.0);
        assertThat(stages.get(3).get("conversionPercent").asDouble()).isEqualTo(100.0);
        // Org-wide funnel carries no step detail; job-scoped funnel exposes
        // the REAL snapshotted pipeline steps.
        assertThat(funnel.get("steps").isNull()).isTrue();
        JsonNode jobFunnel = body(getJson(scenario.tenant(),
                analyticsUrl(scenario, "funnel") + "?jobId=" + scenario.jobId()), 200);
        assertThat(jobFunnel.get("steps")).hasSize(2);
        assertThat(jobFunnel.get("steps").get(0).get("title").asText())
                .isEqualTo("Knowledge check");
        assertThat(jobFunnel.get("steps").get(0).get("completed").asLong()).isEqualTo(1);

        // Activity reflects the real events, newest first.
        JsonNode activity = body(getJson(scenario.tenant(), analyticsUrl(scenario, "activity")),
                200);
        List<String> types = StreamSupport.stream(activity.spliterator(), false)
                .map(item -> item.get("type").asText()).toList();
        assertThat(types).contains("ASSESSMENT_COMPLETED", "DECISION_MADE", "INVITATION_SENT",
                "SCORE_CALCULATED");
        assertThat(activity.get(0).get("candidateName").isNull()).isFalse();

        // Analytics GETs never write audit rows (P11 §46).
        assertThat(auditLogRepository.findAll()).extracting(log -> log.getAction())
                .noneMatch(action -> action.contains("ANALYTICS"));
    }

    // ------------------------------------------------------------------
    // Latest-score / latest-decision selection
    // ------------------------------------------------------------------

    @Test
    void recalculationsAndDecisionHistoryNeverInflateCounts() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        completeSession(scenario, "o1", "o2", "Dependency injection");

        // Three calculations for the SAME candidate...
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score", Map.of()), 201);
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score/recalculate",
                Map.of()), 201);
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score/recalculate",
                Map.of()), 201);
        // ...and a decision history MAYBE → HIRE.
        body(post(scenario.tenant(), applicationUrl(scenario) + "/decision",
                Map.of("decision", "MAYBE")), 201);
        body(post(scenario.tenant(), applicationUrl(scenario) + "/decision",
                Map.of("decision", "HIRE", "reason", "confirmed")), 201);

        // One candidate stays ONE candidate everywhere.
        JsonNode scores = body(getJson(scenario.tenant(), analyticsUrl(scenario, "scores")), 200);
        assertThat(scores.get("evaluatedApplications").asLong()).isEqualTo(1);
        assertThat(scores.get("averageScore").asDouble()).isEqualTo(66.67);
        long total = StreamSupport.stream(scores.get("buckets").spliterator(), false)
                .mapToLong(bucket -> bucket.get("count").asLong()).sum();
        assertThat(total).isEqualTo(1);
        // 66.67 falls in the 61–80 bucket.
        assertThat(scores.get("buckets").get(3).get("count").asLong()).isEqualTo(1);
        // Weekly trend: one point, one candidate — not three.
        assertThat(scores.get("trend")).hasSize(1);
        assertThat(scores.get("trend").get(0).get("count").asLong()).isEqualTo(1);

        // Historical decisions never inflate the distribution.
        JsonNode decisions = body(getJson(scenario.tenant(),
                analyticsUrl(scenario, "decisions")), 200);
        assertThat(decisions.get("decided").asLong()).isEqualTo(1);
        assertThat(decisions.get("hire").asLong()).isEqualTo(1);
        assertThat(decisions.get("maybe").asLong()).isZero();
        assertThat(decisions.get("noHire").asLong()).isZero();
        assertThat(decisions.get("hireRate").asDouble()).isEqualTo(100.0);
        assertThat(decisions.get("decisionRate").asDouble()).isEqualTo(100.0);

        // The overview counts the same single evaluated application.
        JsonNode overview = body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")),
                200);
        assertThat(overview.get("evaluated").asLong()).isEqualTo(1);
        assertThat(overview.get("decided").asLong()).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // Skills + manual review metrics
    // ------------------------------------------------------------------

    @Test
    void skillAveragesUseEvaluatedEvidenceOnlyAndReviewStateIsHonest() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        // Unmatched QROC → MANUAL_REVIEW_REQUIRED (partial totals).
        completeSession(scenario, "o1", "o1", "An original phrasing of the concept");
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score", Map.of()), 201);

        // Pending review: counted as pending, but NEVER as a completed
        // score — no average, no buckets, no skills from partial data.
        JsonNode overview = body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")),
                200);
        assertThat(overview.get("manualReviewPending").asLong()).isEqualTo(1);
        assertThat(overview.get("evaluated").asLong()).isEqualTo(1);
        assertThat(overview.get("averageScore").isNull()).isTrue();
        JsonNode pendingSkills = body(getJson(scenario.tenant(),
                analyticsUrl(scenario, "skills")), 200);
        assertThat(pendingSkills.get("skills")).isEmpty();

        // Complete the review and recalculate.
        body(JobTestSupport.putJson(mockMvc, scenario.tenant().token(),
                applicationUrl(scenario) + "/questions/" + scenario.qrocQuestion()
                        + "/manual-evaluation",
                Map.of("criteria", List.of(Map.of("id", "correctness", "score", 8)))), 200);
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score/recalculate",
                Map.of()), 201);

        JsonNode after = body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")),
                200);
        assertThat(after.get("manualReviewPending").asLong()).isZero();
        assertThat(after.get("averageScore").isNull()).isFalse();

        JsonNode skills = body(getJson(scenario.tenant(), analyticsUrl(scenario, "skills")), 200);
        assertThat(skills.get("skills")).hasSize(1);
        JsonNode skill = skills.get("skills").get(0);
        assertThat(skill.get("name").asText()).isNotBlank();
        assertThat(skill.get("evaluatedCount").asLong()).isEqualTo(1);
        assertThat(skill.get("averagePercent").isNull()).isFalse();
    }

    // ------------------------------------------------------------------
    // Date filtering, validation, empty windows
    // ------------------------------------------------------------------

    @Test
    void dateWindowsFilterHonestlyAndInvalidPeriodsAreRejected() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        completeSession(scenario, "o1", "o2", "Dependency injection");
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score", Map.of()), 201);

        // A window far in the past: zero cohort, null rates, NO fake zeros
        // for averages — but hasAnyData still says the org is not empty.
        JsonNode empty = body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")
                + "?from=2000-01-01&to=2000-01-31"), 200);
        assertThat(empty.get("applications").asLong()).isZero();
        assertThat(empty.get("completionRate").isNull()).isTrue();
        assertThat(empty.get("averageScore").isNull()).isTrue();
        assertThat(empty.get("completionTime").get("averageSeconds").isNull()).isTrue();
        assertThat(empty.get("hasAnyData").asBoolean()).isTrue();
        assertThat(body(getJson(scenario.tenant(), analyticsUrl(scenario, "scores")
                + "?from=2000-01-01&to=2000-01-31"), 200)
                .get("evaluatedApplications").asLong()).isZero();

        // The current window (default last 30 days) sees the data.
        assertThat(body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")), 200)
                .get("applications").asLong()).isEqualTo(1);

        // Invalid periods are explicit 422s.
        assertThat(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")
                + "?from=2026-05-10&to=2026-05-01").getResponse().getStatus()).isEqualTo(422);
        assertThat(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")
                + "?from=2020-01-01&to=2026-01-01").getResponse().getStatus()).isEqualTo(422);
    }

    // ------------------------------------------------------------------
    // Job performance table + job filter
    // ------------------------------------------------------------------

    @Test
    void jobTableAggregatesPerJobAndJobFilterMatches() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        completeSession(scenario, "o1", "o2", "Dependency injection");
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score", Map.of()), 201);
        body(post(scenario.tenant(), applicationUrl(scenario) + "/decision",
                Map.of("decision", "HIRE", "reason", "strong")), 201);
        String quietJob = JobTestSupport.createJob(mockMvc, scenario.tenant(), "Quiet job");

        JsonNode jobs = body(getJson(scenario.tenant(), analyticsUrl(scenario, "jobs")), 200);
        assertThat(jobs).hasSize(2);
        // Default sort: applications desc → the active job first.
        JsonNode activeRow = jobs.get(0);
        assertThat(activeRow.get("title").asText()).startsWith("Session job");
        assertThat(activeRow.get("applications").asLong()).isEqualTo(1);
        assertThat(activeRow.get("completed").asLong()).isEqualTo(1);
        assertThat(activeRow.get("completionRate").asDouble()).isEqualTo(100.0);
        assertThat(activeRow.get("averageScore").asDouble()).isEqualTo(66.67);
        assertThat(activeRow.get("hired").asLong()).isEqualTo(1);
        assertThat(activeRow.get("rejected").asLong()).isZero();
        JsonNode quietRow = jobs.get(1);
        assertThat(quietRow.get("title").asText()).isEqualTo("Quiet job");
        assertThat(quietRow.get("applications").asLong()).isZero();
        // No data → null rate and score, never fabricated zeros.
        assertThat(quietRow.get("completionRate").isNull()).isTrue();
        assertThat(quietRow.get("averageScore").isNull()).isTrue();

        // Ascending score sort puts the no-data job first (nulls first).
        JsonNode byScore = body(getJson(scenario.tenant(), analyticsUrl(scenario, "jobs")
                + "?sort=score&direction=asc"), 200);
        assertThat(byScore.get(0).get("title").asText()).isEqualTo("Quiet job");

        // The job filter narrows every dataset to that job's cohort — the
        // numbers match the job row exactly (P11 §52.16).
        JsonNode filtered = body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")
                + "?jobId=" + scenario.jobId()), 200);
        assertThat(filtered.get("applications").asLong()).isEqualTo(1);
        assertThat(filtered.get("averageScore").asDouble()).isEqualTo(66.67);
        JsonNode quiet = body(getJson(scenario.tenant(), analyticsUrl(scenario, "overview")
                + "?jobId=" + quietJob), 200);
        assertThat(quiet.get("applications").asLong()).isZero();
        assertThat(quiet.get("averageScore").isNull()).isTrue();
    }

    // ------------------------------------------------------------------
    // Security: authentication, tenant isolation
    // ------------------------------------------------------------------

    @Test
    void analyticsAreClosedAnonymouslyAndTenantIsolated() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        completeSession(scenario, "o1", "o2", "Dependency injection");
        body(post(scenario.tenant(), applicationUrl(scenario) + "/score", Map.of()), 201);

        // Anonymous requests are rejected everywhere.
        for (String endpoint : List.of("overview", "funnel", "scores", "decisions", "skills",
                "activity", "jobs")) {
            assertThat(JobTestSupport.getJson(mockMvc, null,
                    analyticsUrl(scenario, endpoint)).getResponse().getStatus())
                    .as(endpoint).isEqualTo(401);
        }

        // A foreign organization path is blocked outright; the victim's
        // job id inside the attacker's own org is a plain 404 — analytics
        // never confirms foreign resources exist.
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "an-attacker-" + System.nanoTime() + "@example.com", "Attacker");
        assertThat(JobTestSupport.getJson(mockMvc, attacker.token(),
                analyticsUrl(scenario, "overview")).getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + attacker.orgId() + "/analytics/overview?jobId="
                        + scenario.jobId()).getResponse().getStatus()).isEqualTo(404);

        // The attacker's own analytics see NOTHING of the victim's data.
        JsonNode foreign = body(JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + attacker.orgId() + "/analytics/overview"), 200);
        assertThat(foreign.get("hasAnyData").asBoolean()).isFalse();
        assertThat(foreign.get("applications").asLong()).isZero();
        assertThat(foreign.get("averageScore").isNull()).isTrue();
        assertThat(body(JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + attacker.orgId() + "/analytics/activity"), 200)).isEmpty();
        assertThat(body(JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + attacker.orgId() + "/analytics/jobs"), 200)).isEmpty();
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Runs the whole candidate session with the given three answers. */
    private void completeSession(Scenario scenario, String qcm1Option, String qcm2Option,
            String qrocText) throws Exception {
        String token = scenario.invitationToken();
        SessionTestSupport.accept(mockMvc, token);
        SessionTestSupport.start(mockMvc, token);
        SessionTestSupport.startStep(mockMvc, token, 1);
        SessionTestSupport.saveAnswer(mockMvc, token, 1, scenario.qcmQuestion1(),
                Map.of("selectedOptionIds", List.of(qcm1Option)));
        SessionTestSupport.saveAnswer(mockMvc, token, 1, scenario.qcmQuestion2(),
                Map.of("selectedOptionIds", List.of(qcm2Option)));
        SessionTestSupport.submitStep(mockMvc, token, 1);
        SessionTestSupport.startStep(mockMvc, token, 2);
        SessionTestSupport.saveAnswer(mockMvc, token, 2, scenario.qrocQuestion(),
                Map.of("text", qrocText));
        SessionTestSupport.submitStep(mockMvc, token, 2);
        MvcResult completed = SessionTestSupport.complete(mockMvc, token);
        if (completed.getResponse().getStatus() != 200) {
            throw new AssertionError("Completion failed: "
                    + completed.getResponse().getContentAsString());
        }
    }

    private String analyticsUrl(Scenario scenario, String endpoint) {
        return "/api/v1/orgs/" + scenario.tenant().orgId() + "/analytics/" + endpoint;
    }

    private String applicationUrl(Scenario scenario) {
        return "/api/v1/orgs/" + scenario.tenant().orgId() + "/applications/"
                + scenario.applicationId();
    }

    private MvcResult getJson(TenantSession session, String url) throws Exception {
        return JobTestSupport.getJson(mockMvc, session.token(), url);
    }

    private MvcResult post(TenantSession session, String url, Object bodyContent)
            throws Exception {
        return JobTestSupport.postJson(mockMvc, session.token(), url, bodyContent);
    }

    private JsonNode body(MvcResult result, int expectedStatus) throws Exception {
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(expectedStatus);
        return JobTestSupport.bodyOf(result);
    }
}
