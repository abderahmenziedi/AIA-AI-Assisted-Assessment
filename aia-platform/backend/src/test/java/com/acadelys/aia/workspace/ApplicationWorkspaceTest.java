package com.acadelys.aia.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.candidate.CandidateTestSupport;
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
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * End-to-end application workspace tests (P10 §45): the composed workspace
 * read, the derived timeline, notes CRUD with author-only editing, the
 * append-only decision flow with its guard rails, the enriched job list
 * with server-side filters/sorts, RBAC, tenant isolation and audit.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApplicationWorkspaceTest {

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
    // Workspace view + timeline
    // ------------------------------------------------------------------

    @Test
    void workspaceComposesCandidateJobAssessmentScoreAndDecisionState() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);

        // Before any candidate activity: identity + invitation, no session.
        JsonNode before = body(get(scenario.tenant(), workspaceUrl(scenario)), 200);
        assertThat(before.get("candidate").get("fullName").asText()).isEqualTo("Test Candidate");
        assertThat(before.get("candidate").get("email").asText()).contains("@example.com");
        assertThat(before.get("job").get("title").asText()).startsWith("Session job");
        assertThat(before.get("status").asText()).isEqualTo("INVITED");
        assertThat(before.get("invitation").get("status").asText()).isEqualTo("SENT");
        assertThat(before.get("assessment").isNull()).isTrue();
        assertThat(before.get("score").isNull()).isTrue();
        assertThat(before.get("decision").get("current").isNull()).isTrue();
        assertThat(before.get("decision").get("blocked").asBoolean()).isFalse();
        assertThat(before.get("noteCount").asLong()).isZero();
        // No internal ids anywhere in the payload.
        assertThat(before.toString()).doesNotContain("\"orgId\"");

        // Candidate completes; the pipeline progress mirrors the REAL
        // snapshotted steps and the score is explicitly NOT_STARTED —
        // never a fabricated zero.
        completeSession(scenario, "o1", "o2", "Dependency injection");
        JsonNode completed = body(get(scenario.tenant(), workspaceUrl(scenario)), 200);
        assertThat(completed.get("status").asText()).isEqualTo("ACCEPTED");
        JsonNode assessment = completed.get("assessment");
        assertThat(assessment.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(assessment.get("steps")).hasSize(2);
        assertThat(assessment.get("steps").get(0).get("title").asText())
                .isEqualTo("Knowledge check");
        assertThat(assessment.get("steps").get(0).get("status").asText()).isEqualTo("COMPLETED");
        assertThat(assessment.get("steps").get(1).get("type").asText()).isEqualTo("QROC");
        assertThat(completed.get("score").get("state").asText()).isEqualTo("NOT_STARTED");
        assertThat(completed.get("score").get("totalPercent").isNull()).isTrue();

        // After calculation the summary carries the P9 numbers.
        body(post(scenario.tenant(), scoreUrl(scenario), Map.of()), 201);
        JsonNode scored = body(get(scenario.tenant(), workspaceUrl(scenario)), 200);
        JsonNode score = scored.get("score");
        assertThat(score.get("state").asText()).isEqualTo("COMPLETED");
        assertThat(score.get("verdict").asText()).isEqualTo("MAYBE");
        assertThat(score.get("totalPercent").asDouble()).isEqualTo(66.67);
        assertThat(score.get("skillCount").asInt()).isEqualTo(1);
        assertThat(score.get("evaluatedSkillCount").asInt()).isEqualTo(1);
        assertThat(score.get("pendingReviewCount").asInt()).isZero();

        // Timeline: real events only, newest first, with actor names.
        JsonNode timeline = body(get(scenario.tenant(),
                applicationUrl(scenario) + "/timeline"), 200);
        List<String> types = StreamSupport.stream(timeline.spliterator(), false)
                .map(event -> event.get("type").asText()).toList();
        assertThat(types).contains("APPLICATION_CREATED", "INVITATION_SENT",
                "INVITATION_ACCEPTED", "ASSESSMENT_STARTED", "ASSESSMENT_COMPLETED",
                "SCORE_CALCULATED");
        assertThat(types.indexOf("SCORE_CALCULATED"))
                .isLessThan(types.indexOf("APPLICATION_CREATED"));
        JsonNode calculated = timeline.get(types.indexOf("SCORE_CALCULATED"));
        assertThat(calculated.get("actorName").asText()).isEqualTo("Session Owner");
        assertThat(calculated.get("detail").asText()).contains("66.67");
    }

    // ------------------------------------------------------------------
    // Notes
    // ------------------------------------------------------------------

    @Test
    void notesAreCrudableAndStrictlyAuthorOwned() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        String notesUrl = applicationUrl(scenario) + "/notes";

        // Empty body is rejected; a real note is created and listed.
        MvcResult blank = post(scenario.tenant(), notesUrl, Map.of("body", "  "));
        assertThat(blank.getResponse().getStatus()).isEqualTo(422);
        JsonNode note = body(post(scenario.tenant(), notesUrl,
                Map.of("body", "Strong backend fundamentals.")), 201);
        assertThat(note.get("body").asText()).isEqualTo("Strong backend fundamentals.");
        assertThat(note.get("authorName").asText()).isEqualTo("Session Owner");
        assertThat(note.get("editable").asBoolean()).isTrue();

        // An INTERVIEWER of the same org writes too — but cannot edit or
        // delete someone else's note (author-only, regardless of role).
        TenantSession interviewer = joinAs(scenario, Role.INTERVIEWER, "ws-interviewer");
        JsonNode theirNote = body(post(interviewer, notesUrl,
                Map.of("body", "System design needs deeper review.")), 201);

        MvcResult foreignEdit = JobTestSupport.patchJson(mockMvc, interviewer.token(),
                notesUrl + "/" + note.get("id").asText(), Map.of("body", "hijacked"));
        assertThat(foreignEdit.getResponse().getStatus()).isEqualTo(403);
        assertThat(foreignEdit.getResponse().getContentAsString()).contains("NOTE_NOT_EDITABLE");
        MvcResult foreignDelete = JobTestSupport.deleteJson(mockMvc, interviewer.token(),
                notesUrl + "/" + note.get("id").asText());
        assertThat(foreignDelete.getResponse().getStatus()).isEqualTo(403);

        // The author edits and the update is visible with its timestamp.
        JsonNode edited = body(JobTestSupport.patchJson(mockMvc, scenario.tenant().token(),
                notesUrl + "/" + note.get("id").asText(),
                Map.of("body", "Strong fundamentals. Needs system-design review.")), 200);
        assertThat(edited.get("updatedAt").isNull()).isFalse();

        JsonNode list = body(get(scenario.tenant(), notesUrl), 200);
        assertThat(list).hasSize(2);
        // Newest first; the interviewer's note is not editable for us.
        assertThat(list.get(0).get("id").asText()).isEqualTo(theirNote.get("id").asText());
        assertThat(list.get(0).get("editable").asBoolean()).isFalse();
        assertThat(list.get(1).get("body").asText()).contains("system-design review");

        // Deleting an own note works; the workspace count follows.
        MvcResult deleted = JobTestSupport.deleteJson(mockMvc, scenario.tenant().token(),
                notesUrl + "/" + note.get("id").asText());
        assertThat(deleted.getResponse().getStatus()).isEqualTo(204);
        assertThat(body(get(scenario.tenant(), workspaceUrl(scenario)), 200)
                .get("noteCount").asLong()).isEqualTo(1);

        assertThat(auditLogRepository.findAll()).extracting(AuditLog::getAction)
                .contains("APPLICATION_NOTE_CREATED", "APPLICATION_NOTE_UPDATED",
                        "APPLICATION_NOTE_DELETED");
        // Note bodies never reach the audit trail.
        auditLogRepository.findAll().stream()
                .filter(log -> log.getAction().startsWith("APPLICATION_NOTE"))
                .forEach(log -> assertThat(String.valueOf(log.getMetadataJson()))
                        .doesNotContain("fundamentals"));
    }

    // ------------------------------------------------------------------
    // Decisions
    // ------------------------------------------------------------------

    @Test
    void decisionsAreGuardedAppendOnlyAndAudited() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        String decisionUrl = applicationUrl(scenario) + "/decision";
        // Unmatched QROC → score lands in MANUAL_REVIEW_REQUIRED.
        completeSession(scenario, "o1", "o1", "An original phrasing of the concept");
        body(post(scenario.tenant(), scoreUrl(scenario), Map.of()), 201);

        // Pending review blocks ANY decision with an explanation.
        MvcResult blocked = post(scenario.tenant(), decisionUrl,
                Map.of("decision", "HIRE", "reason", "great"));
        assertThat(blocked.getResponse().getStatus()).isEqualTo(409);
        assertThat(blocked.getResponse().getContentAsString()).contains("DECISION_BLOCKED");
        JsonNode workspace = body(get(scenario.tenant(), workspaceUrl(scenario)), 200);
        assertThat(workspace.get("decision").get("blocked").asBoolean()).isTrue();
        assertThat(workspace.get("decision").get("blockedReason").asText())
                .contains("required evaluations");

        // Complete the review; the block lifts after recalculation.
        body(JobTestSupport.putJson(mockMvc, scenario.tenant().token(),
                applicationUrl(scenario) + "/questions/" + scenario.qrocQuestion()
                        + "/manual-evaluation",
                Map.of("criteria", List.of(Map.of("id", "correctness", "score", 8)))), 200);
        body(post(scenario.tenant(), scoreUrl(scenario) + "/recalculate", Map.of()), 201);

        // NO_HIRE without a reason is refused explicitly.
        MvcResult noReason = post(scenario.tenant(), decisionUrl, Map.of("decision", "NO_HIRE"));
        assertThat(noReason.getResponse().getStatus()).isEqualTo(422);
        assertThat(noReason.getResponse().getContentAsString())
                .contains("DECISION_REASON_REQUIRED");

        // First decision: MAYBE. History is created.
        JsonNode first = body(post(scenario.tenant(), decisionUrl,
                Map.of("decision", "MAYBE")), 201);
        assertThat(first).hasSize(1);
        assertThat(first.get(0).get("decision").asText()).isEqualTo("MAYBE");
        assertThat(first.get(0).get("decidedBy").asText()).isEqualTo("Session Owner");

        // Recording the identical decision again is a conflict.
        MvcResult identical = post(scenario.tenant(), decisionUrl, Map.of("decision", "MAYBE"));
        assertThat(identical.getResponse().getStatus()).isEqualTo(409);
        assertThat(identical.getResponse().getContentAsString()).contains("DECISION_CONFLICT");

        // The optimistic guard catches decisions made on stale state.
        MvcResult stale = post(scenario.tenant(), decisionUrl,
                Map.of("decision", "HIRE", "expectedCurrent", "NONE"));
        assertThat(stale.getResponse().getStatus()).isEqualTo(409);
        assertThat(stale.getResponse().getContentAsString()).contains("DECISION_CONFLICT");

        // A correct guard passes; history keeps BOTH decisions, newest first.
        JsonNode history = body(post(scenario.tenant(), decisionUrl, Map.of("decision", "HIRE",
                "reason", "Strong evidence across all skills",
                "expectedCurrent", "MAYBE")), 201);
        assertThat(history).hasSize(2);
        assertThat(history.get(0).get("decision").asText()).isEqualTo("HIRE");
        assertThat(history.get(0).get("reason").asText()).contains("Strong evidence");
        assertThat(history.get(1).get("decision").asText()).isEqualTo("MAYBE");

        // The GET endpoint serves the same immutable history.
        JsonNode fetched = body(get(scenario.tenant(),
                applicationUrl(scenario) + "/decisions"), 200);
        assertThat(fetched).hasSize(2);

        // The workspace exposes the current decision.
        JsonNode current = body(get(scenario.tenant(), workspaceUrl(scenario)), 200)
                .get("decision").get("current");
        assertThat(current.get("decision").asText()).isEqualTo("HIRE");

        // An INTERVIEWER may read but never decide (least privilege).
        TenantSession interviewer = joinAs(scenario, Role.INTERVIEWER, "ws-decider");
        assertThat(get(interviewer, applicationUrl(scenario) + "/decisions")
                .getResponse().getStatus()).isEqualTo(200);
        MvcResult denied = post(interviewer, decisionUrl, Map.of("decision", "NO_HIRE",
                "reason", "not my call"));
        assertThat(denied.getResponse().getStatus()).isEqualTo(403);

        // Audit: the decision value is metadata; the reason never is.
        List<AuditLog> logs = auditLogRepository.findAll().stream()
                .filter(log -> "APPLICATION_DECISION_MADE".equals(log.getAction())).toList();
        assertThat(logs).isNotEmpty();
        logs.forEach(log -> assertThat(String.valueOf(log.getMetadataJson()))
                .doesNotContain("Strong evidence"));

        // Timeline shows both decisions.
        JsonNode timeline = body(get(scenario.tenant(),
                applicationUrl(scenario) + "/timeline"), 200);
        long decisionEvents = StreamSupport.stream(timeline.spliterator(), false)
                .filter(event -> "DECISION_MADE".equals(event.get("type").asText())).count();
        assertThat(decisionEvents).isEqualTo(2);
    }

    // ------------------------------------------------------------------
    // Enriched job list + metrics
    // ------------------------------------------------------------------

    @Test
    void jobListIsEnrichedFilteredAndSortedServerSide() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        String listUrl = "/api/v1/orgs/" + scenario.tenant().orgId() + "/jobs/"
                + scenario.jobId() + "/applications/workspace";

        // Candidate A: completed + scored 66.67 + decided HIRE.
        completeSession(scenario, "o1", "o2", "Dependency injection");
        body(post(scenario.tenant(), scoreUrl(scenario), Map.of()), 201);
        body(post(scenario.tenant(), applicationUrl(scenario) + "/decision",
                Map.of("decision", "HIRE", "reason", "ok")), 201);

        // Candidate B: invited, never started.
        JsonNode applicationB = CandidateTestSupport.addCandidate(mockMvc, scenario.tenant(),
                scenario.jobId(), "ws-b@example.com", "Beta Waiting");
        CandidateTestSupport.invite(mockMvc, scenario.tenant(),
                applicationB.get("id").asText(), 7);

        // Full page: both rows, enriched.
        JsonNode page = body(get(scenario.tenant(), listUrl), 200);
        assertThat(page.get("totalItems").asLong()).isEqualTo(2);
        JsonNode rowB = page.get("items").get(0); // createdAt desc → B first
        assertThat(rowB.get("candidateName").asText()).isEqualTo("Beta Waiting");
        assertThat(rowB.get("assessmentStatus").isNull()).isTrue();
        assertThat(rowB.get("scoreState").isNull()).isTrue();
        JsonNode rowA = page.get("items").get(1);
        assertThat(rowA.get("assessmentStatus").asText()).isEqualTo("COMPLETED");
        assertThat(rowA.get("scoreState").asText()).isEqualTo("COMPLETED");
        assertThat(rowA.get("scorePercent").asDouble()).isEqualTo(66.67);
        assertThat(rowA.get("verdict").asText()).isEqualTo("MAYBE");
        assertThat(rowA.get("decision").asText()).isEqualTo("HIRE");

        // Server-side filters.
        assertThat(body(get(scenario.tenant(), listUrl + "?decision=HIRE"), 200)
                .get("totalItems").asLong()).isEqualTo(1);
        assertThat(body(get(scenario.tenant(), listUrl + "?decision=NONE"), 200)
                .get("items").get(0).get("candidateName").asText()).isEqualTo("Beta Waiting");
        assertThat(body(get(scenario.tenant(), listUrl + "?assessment=COMPLETED"), 200)
                .get("totalItems").asLong()).isEqualTo(1);
        assertThat(body(get(scenario.tenant(), listUrl + "?assessment=NONE"), 200)
                .get("totalItems").asLong()).isEqualTo(1);
        assertThat(body(get(scenario.tenant(), listUrl + "?minScore=50&maxScore=70"), 200)
                .get("totalItems").asLong()).isEqualTo(1);
        assertThat(body(get(scenario.tenant(), listUrl + "?minScore=90"), 200)
                .get("totalItems").asLong()).isZero();
        assertThat(body(get(scenario.tenant(), listUrl + "?needsReview=true"), 200)
                .get("totalItems").asLong()).isZero();
        assertThat(body(get(scenario.tenant(), listUrl + "?q=beta"), 200)
                .get("items").get(0).get("candidateName").asText()).isEqualTo("Beta Waiting");
        MvcResult badFilter = get(scenario.tenant(), listUrl + "?assessment=WRONG");
        assertThat(badFilter.getResponse().getStatus()).isEqualTo(422);

        // Score sorting puts the scored candidate first, nulls last.
        JsonNode byScore = body(get(scenario.tenant(),
                listUrl + "?sort=score&direction=desc"), 200);
        assertThat(byScore.get("items").get(0).get("candidateName").asText())
                .isEqualTo("Test Candidate");
        JsonNode reviewFirst = body(get(scenario.tenant(), listUrl + "?sort=reviewFirst"), 200);
        assertThat(reviewFirst.get("totalItems").asLong()).isEqualTo(2);

        // Metrics are honest counts.
        JsonNode metrics = body(get(scenario.tenant(), "/api/v1/orgs/"
                + scenario.tenant().orgId() + "/jobs/" + scenario.jobId()
                + "/applications/metrics"), 200);
        assertThat(metrics.get("applications").asLong()).isEqualTo(2);
        assertThat(metrics.get("completedAssessments").asLong()).isEqualTo(1);
        assertThat(metrics.get("manualReviews").asLong()).isZero();
        assertThat(metrics.get("averageScorePercent").asDouble()).isEqualTo(66.67);
        assertThat(metrics.get("hired").asLong()).isEqualTo(1);
        assertThat(metrics.get("rejected").asLong()).isZero();
    }

    // ------------------------------------------------------------------
    // Security: anonymous, cross-tenant, candidate isolation
    // ------------------------------------------------------------------

    @Test
    void workspaceSurfaceIsTenantIsolatedAndClosedToCandidates() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);

        // Anonymous requests are rejected on every workspace endpoint.
        for (String url : List.of(workspaceUrl(scenario),
                applicationUrl(scenario) + "/timeline",
                applicationUrl(scenario) + "/notes",
                applicationUrl(scenario) + "/decisions")) {
            assertThat(JobTestSupport.getJson(mockMvc, null, url).getResponse().getStatus())
                    .as(url).isEqualTo(401);
        }

        // A foreign organization path is blocked outright (403), and the
        // victim's ids inside the attacker's own org resolve to plain 404s
        // — no existence hints, nothing leaks.
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "ws-attacker-" + System.nanoTime() + "@example.com", "Attacker");
        assertThat(get(attacker, workspaceUrl(scenario)).getResponse().getStatus())
                .isEqualTo(403);
        String attackerBase = "/api/v1/orgs/" + attacker.orgId() + "/applications/"
                + scenario.applicationId();
        assertThat(get(attacker, attackerBase + "/workspace").getResponse().getStatus())
                .isEqualTo(404);
        assertThat(get(attacker, attackerBase + "/timeline").getResponse().getStatus())
                .isEqualTo(404);
        assertThat(get(attacker, attackerBase + "/notes").getResponse().getStatus())
                .isEqualTo(404);
        assertThat(JobTestSupport.postJson(mockMvc, attacker.token(),
                attackerBase + "/decision", Map.of("decision", "HIRE", "reason", "x"))
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(get(attacker, "/api/v1/orgs/" + attacker.orgId() + "/jobs/"
                + scenario.jobId() + "/applications/workspace").getResponse().getStatus())
                .isEqualTo(404);

        // The candidate runtime never exposes notes or decisions: its
        // surface is token-based and the recruiter endpoints reject the
        // anonymous candidate context above. Sanity-check the runtime
        // payload itself stays free of workspace material.
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        body(post(scenario.tenant(), applicationUrl(scenario) + "/notes",
                Map.of("body", "internal-only observation")), 201);
        MvcResult runtime = SessionTestSupport.state(mockMvc, scenario.invitationToken());
        assertThat(runtime.getResponse().getStatus()).isEqualTo(200);
        assertThat(runtime.getResponse().getContentAsString())
                .doesNotContain("internal-only observation")
                .doesNotContain("decision");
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

    /** Registers a fresh user and joins them into the scenario org. */
    private TenantSession joinAs(Scenario scenario, String roleName, String label)
            throws Exception {
        String email = label + "-" + System.nanoTime() + "@example.com";
        TenantSession member = JobTestSupport.newTenant(mockMvc, email, "Ws " + label);
        var organization = organizationRepository
                .findByPublicId(scenario.tenant().orgId()).orElseThrow();
        var user = userRepository.findByEmail(email).orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(roleName).orElseThrow();
        memberRepository.save(OrganizationMember.join(organization, user.getId(), role,
                LocalDateTime.now()));
        return member;
    }

    private String applicationUrl(Scenario scenario) {
        return "/api/v1/orgs/" + scenario.tenant().orgId() + "/applications/"
                + scenario.applicationId();
    }

    private String workspaceUrl(Scenario scenario) {
        return applicationUrl(scenario) + "/workspace";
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
