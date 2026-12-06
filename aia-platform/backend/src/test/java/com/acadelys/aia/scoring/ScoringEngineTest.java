package com.acadelys.aia.scoring;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.organization.domain.OrganizationMember;
import com.acadelys.aia.organization.domain.Role;
import com.acadelys.aia.organization.infrastructure.OrganizationMemberRepository;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.acadelys.aia.organization.infrastructure.RoleRepository;
import com.acadelys.aia.session.SessionTestSupport;
import com.acadelys.aia.session.SessionTestSupport.Scenario;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end scoring engine tests (P9 §41): calculation over frozen
 * evidence, manual rubric review, recalculation immutability, determinism,
 * penalties, thresholds, override, candidate safety, RBAC, tenant
 * isolation and audit.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ScoringEngineTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private OrganizationMemberRepository memberRepository;

    // ------------------------------------------------------------------
    // Full deterministic lifecycle
    // ------------------------------------------------------------------

    @Test
    void fullyDeterministicSessionScoresSkillsTotalsAndVerdict() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        // qcm1 correct (o1), qcm2 wrong (o2), QROC exact match → 100/0/100
        // over one skill at 10 points each = 66.67%.
        completeSession(scenario, "o1", "o2", "Dependency injection");

        // Before any calculation: an explicit NOT_STARTED state.
        JsonNode empty = body(get(scenario.tenant(), scoreUrl(scenario)), 200);
        assertThat(empty.get("state").asText()).isEqualTo("NOT_STARTED");
        assertThat(empty.get("verdict").isNull()).isTrue();

        JsonNode score = body(post(scenario.tenant(), scoreUrl(scenario), Map.of()), 201);
        assertThat(score.get("state").asText()).isEqualTo("COMPLETED");
        assertThat(score.get("verdict").asText()).isEqualTo("MAYBE");
        assertThat(score.get("totals").get("percent").asDouble()).isEqualTo(66.67);
        assertThat(score.get("totals").get("raw").asDouble()).isEqualTo(20.00);
        assertThat(score.get("totals").get("max").asDouble()).isEqualTo(30.00);
        assertThat(score.get("totals").get("evaluatedPercent").asDouble()).isEqualTo(100.00);
        assertThat(score.get("thresholds").get("hire").asDouble()).isEqualTo(80.00);
        assertThat(score.get("scoringConfigVersion").asInt()).isZero();

        // One skill, three questions, weight 1 (nothing configured).
        assertThat(score.get("skills")).hasSize(1);
        JsonNode skill = score.get("skills").get(0);
        assertThat(skill.get("percent").asDouble()).isEqualTo(66.67);
        assertThat(skill.get("questionCount").asInt()).isEqualTo(3);

        // Per-question scores: statuses, methods and numbers.
        assertThat(score.get("questions")).hasSize(3);
        JsonNode first = score.get("questions").get(0);
        assertThat(first.get("status").asText()).isEqualTo("SCORED");
        assertThat(first.get("method").asText()).isEqualTo("QCM_AUTO");
        assertThat(first.get("percent").asDouble()).isEqualTo(100.00);
        assertThat(score.get("questions").get(1).get("percent").asDouble()).isEqualTo(0.00);
        assertThat(score.get("questions").get(2).get("method").asText()).isEqualTo("QROC_AUTO");

        // A second first-calculation is refused; recalculation is the path.
        MvcResult again = post(scenario.tenant(), scoreUrl(scenario), Map.of());
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        assertThat(again.getResponse().getContentAsString()).contains("SCORE_ALREADY_EXISTS");

        // Evidence drill-down: every question explains itself.
        JsonNode evidence = body(get(scenario.tenant(), scoreUrl(scenario) + "/evidence"), 200);
        assertThat(evidence.get("questions")).hasSize(3);
        JsonNode qcmEvidence = evidence.get("questions").get(0);
        assertThat(qcmEvidence.get("detail").get("mode").asText()).isEqualTo("SINGLE");
        assertThat(qcmEvidence.get("qcmOptions").isArray()).isTrue();
        assertThat(qcmEvidence.get("answer").get("payload").get("selectedOptionIds").get(0)
                .asText()).isEqualTo("o1");
        assertThat(qcmEvidence.get("items").get(0).get("type").asText()).isEqualTo("ANSWER");

        // Determinism (§42): recalculation over the same evidence and the
        // same configuration produces the exact same numbers — but a NEW
        // immutable result; history keeps both.
        JsonNode recalculated = body(
                post(scenario.tenant(), scoreUrl(scenario) + "/recalculate", Map.of()), 201);
        assertThat(recalculated.get("totals").get("percent").asDouble()).isEqualTo(66.67);
        assertThat(recalculated.get("verdict").asText()).isEqualTo("MAYBE");
        assertThat(recalculated.get("resultId").asText())
                .isNotEqualTo(score.get("resultId").asText());
        assertThat(recalculated.get("history")).hasSize(2);
        JsonNode previous = recalculated.get("history").get(1);
        assertThat(previous.get("resultId").asText()).isEqualTo(score.get("resultId").asText());
        assertThat(previous.get("totalPercent").asDouble()).isEqualTo(66.67);
        assertThat(previous.get("current").asBoolean()).isFalse();

        // Candidate-safe result: aggregates only — no verdicts, keys,
        // thresholds or reviewer material anywhere in the payload.
        MvcResult candidate = JobTestSupport.getJson(mockMvc, null,
                SessionTestSupport.RUNTIME + scenario.invitationToken() + "/result");
        assertThat(candidate.getResponse().getStatus()).isEqualTo(200);
        JsonNode candidateBody = JobTestSupport.bodyOf(candidate);
        assertThat(candidateBody.get("status").asText()).isEqualTo("AVAILABLE");
        assertThat(candidateBody.get("overallPercent").asDouble()).isEqualTo(66.67);
        assertThat(candidateBody.get("skills").get(0).get("percent").asText())
                .isEqualTo("66.67");
        String raw = candidate.getResponse().getContentAsString();
        assertThat(raw).doesNotContain("verdict");
        assertThat(raw).doesNotContain("MAYBE");
        assertThat(raw).doesNotContain("thresholds");
        assertThat(raw).doesNotContain("correctOptionIds");
        assertThat(raw).doesNotContain("expectedAnswer");

        // Audit: lifecycle events recorded, no candidate content leaked.
        List<AuditLog> logs = auditLogRepository.findAll();
        assertThat(logs).extracting(AuditLog::getAction)
                .contains("SCORE_CALCULATION_STARTED", "SCORE_CALCULATED", "SCORE_RECALCULATED");
        logs.stream().filter(log -> log.getAction().startsWith("SCORE_"))
                .forEach(log -> assertThat(String.valueOf(log.getMetadataJson()))
                        .doesNotContain("selectedOptionIds")
                        .doesNotContain("Dependency injection"));
    }

    // ------------------------------------------------------------------
    // Manual review + rubric
    // ------------------------------------------------------------------

    @Test
    void unmatchedQrocRequiresManualReviewAndTheRubricCompletesTheScore() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        // Both QCM correct; QROC free text with no deterministic match.
        completeSession(scenario, "o1", "o1", "An original phrasing of the concept");

        JsonNode partial = body(post(scenario.tenant(), scoreUrl(scenario), Map.of()), 201);
        assertThat(partial.get("state").asText()).isEqualTo("MANUAL_REVIEW_REQUIRED");
        assertThat(partial.get("verdict").asText()).isEqualTo("MANUAL_REVIEW");
        // The pending question is EXCLUDED, never a fabricated zero.
        assertThat(partial.get("totals").get("evaluatedPercent").asDouble()).isEqualTo(66.67);
        JsonNode qroc = partial.get("questions").get(2);
        assertThat(qroc.get("status").asText()).isEqualTo("MANUAL_REVIEW_REQUIRED");
        assertThat(qroc.get("percent").isNull()).isTrue();

        // The evidence view offers the rubric for the reviewable question.
        JsonNode evidence = body(get(scenario.tenant(), scoreUrl(scenario) + "/evidence"), 200);
        JsonNode qrocEvidence = evidence.get("questions").get(2);
        assertThat(qrocEvidence.get("reviewable").asBoolean()).isTrue();
        assertThat(qrocEvidence.get("rubric").get(0).get("id").asText()).isEqualTo("correctness");

        // A QCM is never manually reviewable.
        MvcResult qcmReview = JobTestSupport.putJson(mockMvc, scenario.tenant().token(),
                applicationUrl(scenario) + "/questions/" + scenario.qcmQuestion1()
                        + "/manual-evaluation",
                Map.of("criteria", List.of(Map.of("id", "correctness", "score", 5))));
        assertThat(qcmReview.getResponse().getStatus()).isEqualTo(409);
        assertThat(qcmReview.getResponse().getContentAsString())
                .contains("QUESTION_NOT_REVIEWABLE");

        // An incomplete rubric submission is rejected explicitly.
        MvcResult badRubric = JobTestSupport.putJson(mockMvc, scenario.tenant().token(),
                applicationUrl(scenario) + "/questions/" + scenario.qrocQuestion()
                        + "/manual-evaluation",
                Map.of("criteria", List.of(Map.of("id", "unknown", "score", 3))));
        assertThat(badRubric.getResponse().getStatus()).isEqualTo(422);
        assertThat(badRubric.getResponse().getContentAsString()).contains("RUBRIC_INVALID");

        // The reviewer scores the single correctness criterion 8/10.
        JsonNode saved = body(JobTestSupport.putJson(mockMvc, scenario.tenant().token(),
                applicationUrl(scenario) + "/questions/" + scenario.qrocQuestion()
                        + "/manual-evaluation",
                Map.of("criteria", List.of(Map.of("id", "correctness", "score", 8,
                                "note", "Good but incomplete")),
                        "overallNote", "Solid understanding")), 200);
        assertThat(saved.get("percent").asDouble()).isEqualTo(80.00);
        assertThat(saved.get("rawScore").asDouble()).isEqualTo(8.00);

        // The manual evaluation only takes effect through recalculation.
        JsonNode complete = body(
                post(scenario.tenant(), scoreUrl(scenario) + "/recalculate", Map.of()), 201);
        assertThat(complete.get("state").asText()).isEqualTo("COMPLETED");
        // (100 + 100 + 80) / 3 = 93.33 → HIRE at the default 80 threshold.
        assertThat(complete.get("totals").get("percent").asDouble()).isEqualTo(93.33);
        assertThat(complete.get("verdict").asText()).isEqualTo("HIRE");
        JsonNode scoredQroc = complete.get("questions").get(2);
        assertThat(scoredQroc.get("status").asText()).isEqualTo("SCORED");
        assertThat(scoredQroc.get("method").asText()).isEqualTo("RUBRIC_MANUAL");
        assertThat(scoredQroc.get("percent").asDouble()).isEqualTo(80.00);

        assertThat(auditLogRepository.findAll()).extracting(AuditLog::getAction)
                .contains("MANUAL_RUBRIC_SCORED");
    }

    // ------------------------------------------------------------------
    // Configuration versions, thresholds, penalties, override
    // ------------------------------------------------------------------

    @Test
    void configurationVersionsThresholdsPenaltiesAndOverrideAreExplicit() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        completeSession(scenario, "o1", "o2", "Dependency injection");
        String configUrl = "/api/v1/orgs/" + scenario.tenant().orgId() + "/jobs/"
                + scenario.jobId() + "/scoring-config";

        // Defaults: version 0, 80/60 thresholds.
        JsonNode defaults = body(get(scenario.tenant(), configUrl), 200);
        assertThat(defaults.get("versionNo").asInt()).isZero();
        assertThat(defaults.get("thresholds").get("hire").asDouble()).isEqualTo(80.00);

        // Invalid thresholds are rejected, valid ones create version 1.
        MvcResult invalid = JobTestSupport.putJson(mockMvc, scenario.tenant().token(), configUrl,
                Map.of("thresholds", Map.of("hire", 40, "maybe", 60)));
        assertThat(invalid.getResponse().getStatus()).isEqualTo(422);
        assertThat(invalid.getResponse().getContentAsString()).contains("SCORING_CONFIG_INVALID");
        JsonNode v1 = body(JobTestSupport.putJson(mockMvc, scenario.tenant().token(), configUrl,
                Map.of("thresholds", Map.of("hire", 50, "maybe", 30))), 200);
        assertThat(v1.get("versionNo").asInt()).isEqualTo(1);

        // 66.67% with hire >= 50 → HIRE; the calculation pins config v1.
        JsonNode score = body(post(scenario.tenant(), scoreUrl(scenario), Map.of()), 201);
        assertThat(score.get("verdict").asText()).isEqualTo("HIRE");
        assertThat(score.get("scoringConfigVersion").asInt()).isEqualTo(1);
        assertThat(score.get("thresholds").get("hire").asDouble()).isEqualTo(50.00);

        // A penalty without a reason is refused; an attributed one applies
        // in percent points: 66.67 − 20 = 46.67 → MAYBE under v1.
        MvcResult badPenalty = post(scenario.tenant(), scoreUrl(scenario) + "/recalculate",
                Map.of("penalties", List.of(Map.of("points", 20))));
        assertThat(badPenalty.getResponse().getStatus()).isEqualTo(422);
        JsonNode penalized = body(post(scenario.tenant(), scoreUrl(scenario) + "/recalculate",
                Map.of("penalties", List.of(Map.of("reason", "Invalid second submission",
                        "points", 20)))), 201);
        assertThat(penalized.get("totals").get("percent").asDouble()).isEqualTo(46.67);
        assertThat(penalized.get("verdict").asText()).isEqualTo("MAYBE");
        assertThat(penalized.get("penalties").get(0).get("reason").asText())
                .isEqualTo("Invalid second submission");
        assertThat(penalized.get("penalties").get(0).get("actorName").asText()).isNotEmpty();

        // Override: reason mandatory, original verdict preserved, once only.
        MvcResult noReason = post(scenario.tenant(), scoreUrl(scenario) + "/override",
                Map.of("verdict", "HIRE"));
        assertThat(noReason.getResponse().getStatus()).isEqualTo(422);
        JsonNode overridden = body(post(scenario.tenant(), scoreUrl(scenario) + "/override",
                Map.of("verdict", "HIRE", "reason", "Strong referral and portfolio")), 201);
        assertThat(overridden.get("override").get("verdict").asText()).isEqualTo("HIRE");
        assertThat(overridden.get("override").get("originalVerdict").asText())
                .isEqualTo("MAYBE");
        assertThat(overridden.get("override").get("reason").asText())
                .isEqualTo("Strong referral and portfolio");
        MvcResult secondOverride = post(scenario.tenant(), scoreUrl(scenario) + "/override",
                Map.of("verdict", "NO_HIRE", "reason", "Changed my mind"));
        assertThat(secondOverride.getResponse().getStatus()).isEqualTo(409);
        assertThat(secondOverride.getResponse().getContentAsString())
                .contains("OVERRIDE_ALREADY_EXISTS");

        assertThat(auditLogRepository.findAll()).extracting(AuditLog::getAction)
                .contains("SCORING_CONFIG_UPDATED", "MANUAL_SCORE_OVERRIDE");
    }

    // ------------------------------------------------------------------
    // Guards: live sessions, RBAC, tenants, anonymous
    // ------------------------------------------------------------------

    @Test
    void liveSessionsUnauthorizedRolesAndForeignTenantsAreRejected() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        SessionTestSupport.start(mockMvc, scenario.invitationToken());

        // Evidence is not frozen while the candidate is still working.
        MvcResult live = post(scenario.tenant(), scoreUrl(scenario), Map.of());
        assertThat(live.getResponse().getStatus()).isEqualTo(409);
        assertThat(live.getResponse().getContentAsString()).contains("SESSION_NOT_SCORABLE");

        // Anonymous requests never reach the scoring surface.
        MvcResult anonymous = JobTestSupport.getJson(mockMvc, null, scoreUrl(scenario));
        assertThat(anonymous.getResponse().getStatus()).isEqualTo(401);

        // An INTERVIEWER may read and review but never calculates.
        String stamp = String.valueOf(System.nanoTime());
        String interviewerEmail = "score-interviewer-" + stamp + "@example.com";
        TenantSession interviewer = JobTestSupport.newTenant(mockMvc, interviewerEmail,
                "Score Interviewer");
        var organization = organizationRepository
                .findByPublicId(scenario.tenant().orgId()).orElseThrow();
        var user = userRepository.findByEmail(interviewerEmail).orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(Role.INTERVIEWER).orElseThrow();
        memberRepository.save(OrganizationMember.join(organization, user.getId(), role,
                LocalDateTime.now()));

        MvcResult allowedRead = JobTestSupport.getJson(mockMvc, interviewer.token(),
                scoreUrl(scenario));
        assertThat(allowedRead.getResponse().getStatus()).isEqualTo(200);
        MvcResult deniedCalculate = JobTestSupport.postJson(mockMvc, interviewer.token(),
                scoreUrl(scenario), Map.of());
        assertThat(deniedCalculate.getResponse().getStatus()).isEqualTo(403);
        MvcResult deniedOverride = JobTestSupport.postJson(mockMvc, interviewer.token(),
                scoreUrl(scenario) + "/override",
                Map.of("verdict", "HIRE", "reason", "nope"));
        assertThat(deniedOverride.getResponse().getStatus()).isEqualTo(403);

        // Cross-tenant: a foreign org path is blocked outright, and the
        // victim's application id inside the attacker's own org is a plain
        // 404 — no existence hint.
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "score-attacker-" + stamp + "@example.com", "Attacker");
        MvcResult foreignPath = JobTestSupport.getJson(mockMvc, attacker.token(),
                scoreUrl(scenario));
        assertThat(foreignPath.getResponse().getStatus()).isEqualTo(403);
        MvcResult foreignApplication = JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + attacker.orgId() + "/applications/"
                        + scenario.applicationId() + "/score");
        assertThat(foreignApplication.getResponse().getStatus()).isEqualTo(404);

        // The candidate result stays PENDING while nothing is calculated.
        MvcResult pending = JobTestSupport.getJson(mockMvc, null,
                SessionTestSupport.RUNTIME + scenario.invitationToken() + "/result");
        assertThat(pending.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(pending).get("status").asText()).isEqualTo("PENDING");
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

    private String applicationUrl(Scenario scenario) {
        return "/api/v1/orgs/" + scenario.tenant().orgId() + "/applications/"
                + scenario.applicationId();
    }

    private String scoreUrl(Scenario scenario) {
        return applicationUrl(scenario) + "/score";
    }

    private MvcResult get(TenantSession session, String url) throws Exception {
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
