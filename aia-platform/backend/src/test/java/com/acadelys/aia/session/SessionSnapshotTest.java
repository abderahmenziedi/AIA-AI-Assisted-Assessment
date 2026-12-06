package com.acadelys.aia.session;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.question.QuestionTestSupport;
import com.acadelys.aia.session.SessionTestSupport.Scenario;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Reproducibility and timer authority (§7, §11–§13, §24–§25, §52.17–18):
 * a running session never observes recruiter edits, POOL draws freeze at
 * creation, and deadlines are enforced server-side with lazy transitions.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionSnapshotTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void runningSessionsIgnoreLaterQuestionAndPipelineEdits() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        SessionTestSupport.start(mockMvc, scenario.invitationToken());
        JsonNode before = body(SessionTestSupport.startStep(mockMvc,
                scenario.invitationToken(), 1));
        assertThat(before.get("currentStep").get("questions").get(0).get("title").asText())
                .isEqualTo("First QCM question");
        assertThat(before.get("currentStep").get("questions").get(0).get("versionNo").asInt())
                .isEqualTo(1);

        // The question evolves: v2 is drafted, rewritten and published.
        String orgUrl = "/api/v1/orgs/" + scenario.tenant().orgId();
        String skillId = QuestionTestSupport.createSkill(mockMvc, scenario.tenant(),
                "Rewrite " + System.nanoTime());
        JobTestSupport.postJson(mockMvc, scenario.tenant().token(),
                orgUrl + "/questions/" + scenario.qcmQuestion1() + "/versions", Map.of());
        JobTestSupport.patchJson(mockMvc, scenario.tenant().token(),
                orgUrl + "/questions/" + scenario.qcmQuestion1() + "/versions/2",
                Map.of("content", QuestionTestSupport.qcmContent("Rewritten question", skillId)));
        JobTestSupport.postJson(mockMvc, scenario.tenant().token(),
                orgUrl + "/questions/" + scenario.qcmQuestion1() + "/versions/2/publish", Map.of());

        // The pipeline evolves too: a new draft becomes active version 2.
        String pipelineUrl = orgUrl + "/jobs/" + scenario.jobId() + "/pipelines/"
                + scenario.pipelineId();
        MvcResult newDraft = JobTestSupport.putJson(mockMvc, scenario.tenant().token(),
                pipelineUrl + "/draft", Map.of("steps", List.of(
                        SessionTestSupport.stepWithQuestions("QCM", "Completely different step",
                                900, Map.of("mode", "FIXED", "questions",
                                        List.of(Map.of("questionId", scenario.qcmQuestion2())))))));
        assertThat(newDraft.getResponse().getStatus()).isEqualTo(200);
        MvcResult activateV2 = JobTestSupport.postJson(mockMvc, scenario.tenant().token(),
                pipelineUrl + "/versions/2/activate", Map.of());
        assertThat(activateV2.getResponse().getStatus()).isEqualTo(200);

        // The running session still serves the frozen snapshot: same two
        // steps, same question version 1, same title.
        JsonNode after = body(SessionTestSupport.state(mockMvc, scenario.invitationToken()));
        assertThat(after.get("totalSteps").asInt()).isEqualTo(2);
        assertThat(after.get("steps").get(0).get("title").asText()).isEqualTo("Knowledge check");
        JsonNode question = after.get("currentStep").get("questions").get(0);
        assertThat(question.get("versionNo").asInt()).isEqualTo(1);
        assertThat(question.get("title").asText()).isEqualTo("First QCM question");
    }

    @Test
    void poolSelectionsAreDrawnOnceAtCreation() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        var tenant = JobTestSupport.newTenant(mockMvc, "pool-" + suffix + "@example.com",
                "Pool Owner");
        String orgUrl = "/api/v1/orgs/" + tenant.orgId();
        String skillId = QuestionTestSupport.createSkill(mockMvc, tenant, "Pool " + suffix);
        String q1 = QuestionTestSupport.createPublishedQcm(mockMvc, tenant, "Pool Q1", skillId);
        String q2 = QuestionTestSupport.createPublishedQcm(mockMvc, tenant, "Pool Q2", skillId);
        String q3 = QuestionTestSupport.createPublishedQcm(mockMvc, tenant, "Pool Q3", skillId);

        String jobId = JobTestSupport.createJob(mockMvc, tenant, "Pool job " + suffix);
        String pipelineId = JobTestSupport.createPipeline(mockMvc, tenant, jobId, "Pool flow");
        String pipelineUrl = orgUrl + "/jobs/" + jobId + "/pipelines/" + pipelineId;
        JobTestSupport.putJson(mockMvc, tenant.token(), pipelineUrl + "/draft",
                Map.of("steps", List.of(SessionTestSupport.stepWithQuestions("QCM", "Pool step",
                        600, Map.of("mode", "POOL", "poolSize", 2, "questions", List.of(
                                Map.of("questionId", q1), Map.of("questionId", q2),
                                Map.of("questionId", q3)))))));
        JobTestSupport.postJson(mockMvc, tenant.token(), pipelineUrl + "/versions/1/activate",
                Map.of());

        JsonNode application = com.acadelys.aia.candidate.CandidateTestSupport.addCandidate(
                mockMvc, tenant, jobId, "pool-candidate-" + suffix + "@example.com",
                "Pool Candidate");
        JsonNode invitation = com.acadelys.aia.candidate.CandidateTestSupport.invite(mockMvc,
                tenant, application.get("id").asText(), 7);
        String token = com.acadelys.aia.candidate.CandidateTestSupport.tokenOf(invitation);
        SessionTestSupport.accept(mockMvc, token);

        // The frozen draw contains exactly poolSize questions…
        JsonNode ready = body(SessionTestSupport.state(mockMvc, token));
        assertThat(ready.get("steps").get(0).get("questionCount").asInt()).isEqualTo(2);

        // …and stays identical across reloads (drawn once, never re-drawn).
        SessionTestSupport.start(mockMvc, token);
        JsonNode first = body(SessionTestSupport.startStep(mockMvc, token, 1));
        List<String> firstIds = questionIds(first);
        assertThat(firstIds).hasSize(2);
        JsonNode reloaded = body(SessionTestSupport.state(mockMvc, token));
        assertThat(questionIds(reloaded)).isEqualTo(firstIds);
    }

    @Test
    void overdueStepsAreFinalizedServerSideAndTheRuntimeAdvances() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        SessionTestSupport.start(mockMvc, scenario.invitationToken());
        JsonNode step1 = body(SessionTestSupport.startStep(mockMvc,
                scenario.invitationToken(), 1));
        String optionId = SessionTestSupport.firstOptionId(step1, 0);
        SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(), 1,
                scenario.qcmQuestion1(), Map.of("selectedOptionIds", List.of(optionId)));

        // Force the step deadline into the past (UTC — the application
        // clock) — the server notices on the next operation, whatever the
        // client claims.
        jdbc.update("UPDATE session_steps SET expires_at = ? WHERE step_order = 1 "
                + "AND session_id = "
                + "(SELECT s.id FROM sessions s JOIN applications a ON a.id = s.application_id "
                + " WHERE a.public_id = ?)",
                pastUtc(), scenario.applicationId());

        MvcResult lateSave = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                1, scenario.qcmQuestion1(), Map.of("selectedOptionIds", List.of(optionId)));
        assertThat(lateSave.getResponse().getStatus()).isEqualTo(410);
        assertThat(lateSave.getResponse().getContentAsString()).contains("STEP_EXPIRED");

        // The expired step kept its saved answers and the next step opened.
        JsonNode state = body(SessionTestSupport.state(mockMvc, scenario.invitationToken()));
        assertThat(state.get("steps").get(0).get("status").asText()).isEqualTo("EXPIRED");
        assertThat(state.get("steps").get(1).get("status").asText()).isEqualTo("AVAILABLE");
    }

    @Test
    void overdueSessionsExpireTerminallyAndRefuseEveryMutation() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        SessionTestSupport.start(mockMvc, scenario.invitationToken());
        SessionTestSupport.startStep(mockMvc, scenario.invitationToken(), 1);

        jdbc.update("UPDATE sessions SET expires_at = ? "
                + "WHERE application_id = (SELECT id FROM applications WHERE public_id = ?)",
                pastUtc(), scenario.applicationId());

        JsonNode state = body(SessionTestSupport.state(mockMvc, scenario.invitationToken()));
        assertThat(state.get("status").asText()).isEqualTo("EXPIRED");
        assertThat(state.get("steps").get(0).get("status").asText()).isEqualTo("EXPIRED");

        MvcResult mutate = SessionTestSupport.submitStep(mockMvc, scenario.invitationToken(), 1);
        assertThat(mutate.getResponse().getStatus()).isEqualTo(410);
        assertThat(mutate.getResponse().getContentAsString()).contains("SESSION_EXPIRED");

        assertThat(auditLogRepository.findAll().stream().map(AuditLog::getAction))
                .contains("SESSION_EXPIRED");
    }

    /** One minute in the past on the application clock (UTC). */
    private java.sql.Timestamp pastUtc() {
        return java.sql.Timestamp.valueOf(
                java.time.LocalDateTime.now(java.time.ZoneOffset.UTC).minusMinutes(1));
    }

    private List<String> questionIds(JsonNode state) {
        return java.util.stream.StreamSupport
                .stream(state.get("currentStep").get("questions").spliterator(), false)
                .map(question -> question.get("questionId").asText())
                .toList();
    }

    private JsonNode body(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return JobTestSupport.bodyOf(result);
    }
}
