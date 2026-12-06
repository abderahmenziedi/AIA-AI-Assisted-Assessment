package com.acadelys.aia.session;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.session.SessionTestSupport.Scenario;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Full candidate runtime lifecycle (§10, §21–§23, §50 of the phase
 * brief): acceptance creates the session, start/step/answer/submit walk
 * strictly forward, completion is terminal, every important operation is
 * idempotent and audited.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionLifecycleTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private Scenario scenario;

    @BeforeEach
    void setUp() throws Exception {
        scenario = SessionTestSupport.twoStepScenario(mockMvc);
    }

    @Test
    void acceptanceCreatesTheSessionAndTheFullRuntimeFlowCompletesIt() throws Exception {
        // 1. Acceptance reports the assessment as ready (session created).
        JsonNode accepted = SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        assertThat(accepted.get("assessmentReady").asBoolean()).isTrue();

        // 2. READY state: progress visible, no content, no timers running.
        JsonNode ready = body(SessionTestSupport.state(mockMvc, scenario.invitationToken()));
        assertThat(ready.get("status").asText()).isEqualTo("READY");
        assertThat(ready.get("totalSteps").asInt()).isEqualTo(2);
        assertThat(ready.get("completedSteps").asInt()).isZero();
        assertThat(ready.get("startedAt").isNull()).isTrue();
        assertThat(ready.get("steps").get(0).get("status").asText()).isEqualTo("LOCKED");
        assertThat(ready.get("steps").get(0).get("questionCount").asInt()).isEqualTo(2);

        // 3. Start: session timer derives from step durations, server-side.
        JsonNode started = body(SessionTestSupport.start(mockMvc, scenario.invitationToken()));
        assertThat(started.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(started.get("expiresAt").isNull()).isFalse();
        assertThat(started.get("currentStepOrder").asInt()).isEqualTo(1);
        assertThat(started.get("currentStep").get("status").asText()).isEqualTo("AVAILABLE");
        // An AVAILABLE step must not reveal its questions yet.
        assertThat(started.get("currentStep").get("questions").isNull()).isTrue();

        // Idempotent start (retry-safe).
        MvcResult restart = SessionTestSupport.start(mockMvc, scenario.invitationToken());
        assertThat(restart.getResponse().getStatus()).isEqualTo(200);

        // 4. Enter step 1: questions appear, step timer runs, no keys leak.
        JsonNode step1 = body(SessionTestSupport.startStep(mockMvc, scenario.invitationToken(), 1));
        JsonNode currentStep = step1.get("currentStep");
        assertThat(currentStep.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(currentStep.get("expiresAt").isNull()).isFalse();
        assertThat(currentStep.get("questions")).hasSize(2);
        String raw = step1.toString();
        assertThat(raw).doesNotContain("correctOption");
        assertThat(raw).doesNotContain("answerKey");
        assertThat(raw).doesNotContain("expectedAnswer");
        assertThat(raw).doesNotContain("testBundleRef");

        // 5. Autosave: idempotent upsert with a growing server version.
        String optionId = SessionTestSupport.firstOptionId(step1, 0);
        JsonNode firstSave = body(SessionTestSupport.saveAnswer(mockMvc,
                scenario.invitationToken(), 1, scenario.qcmQuestion1(),
                Map.of("selectedOptionIds", List.of(optionId))));
        assertThat(firstSave.get("serverVersion").asInt()).isEqualTo(1);
        JsonNode secondSave = body(SessionTestSupport.saveAnswer(mockMvc,
                scenario.invitationToken(), 1, scenario.qcmQuestion1(),
                Map.of("selectedOptionIds", List.of(optionId))));
        assertThat(secondSave.get("serverVersion").asInt()).isEqualTo(2);

        // 6. The saved answer survives a "reload" (fresh state fetch).
        JsonNode reloaded = body(SessionTestSupport.state(mockMvc, scenario.invitationToken()));
        JsonNode restoredAnswer = reloaded.get("currentStep").get("questions").get(0).get("answer");
        assertThat(restoredAnswer.get("payload").get("selectedOptionIds").get(0).asText())
                .isEqualTo(optionId);
        assertThat(restoredAnswer.get("serverVersion").asInt()).isEqualTo(2);

        // 7. Submit step 1 → step 2 unlocks; resubmission is idempotent.
        JsonNode afterSubmit = body(SessionTestSupport.submitStep(mockMvc,
                scenario.invitationToken(), 1));
        assertThat(afterSubmit.get("steps").get(0).get("status").asText()).isEqualTo("COMPLETED");
        assertThat(afterSubmit.get("steps").get(1).get("status").asText()).isEqualTo("AVAILABLE");
        assertThat(afterSubmit.get("completedSteps").asInt()).isEqualTo(1);
        MvcResult resubmit = SessionTestSupport.submitStep(mockMvc, scenario.invitationToken(), 1);
        assertThat(resubmit.getResponse().getStatus()).isEqualTo(200);

        // A submitted step rejects further writes.
        MvcResult lateWrite = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                1, scenario.qcmQuestion1(), Map.of("selectedOptionIds", List.of(optionId)));
        assertThat(lateWrite.getResponse().getStatus()).isEqualTo(409);
        assertThat(lateWrite.getResponse().getContentAsString()).contains("STEP_NOT_ACTIVE");

        // 8. Step 2 (QROC) and final submission complete the session.
        SessionTestSupport.startStep(mockMvc, scenario.invitationToken(), 2);
        MvcResult qrocSave = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                2, scenario.qrocQuestion(), Map.of("text", "Dependency injection"));
        assertThat(qrocSave.getResponse().getStatus()).isEqualTo(200);
        JsonNode completed = body(SessionTestSupport.submitStep(mockMvc,
                scenario.invitationToken(), 2));
        assertThat(completed.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.get("completedAt").isNull()).isFalse();
        assertThat(completed.get("completedSteps").asInt()).isEqualTo(2);

        // 9. Completion endpoint is a retry-safe no-op afterwards…
        MvcResult completeAgain = SessionTestSupport.complete(mockMvc, scenario.invitationToken());
        assertThat(completeAgain.getResponse().getStatus()).isEqualTo(200);

        // …and the completed session refuses every mutation.
        MvcResult mutate = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                2, scenario.qrocQuestion(), Map.of("text", "changed"));
        assertThat(mutate.getResponse().getStatus()).isEqualTo(409);
        assertThat(mutate.getResponse().getContentAsString()).contains("SESSION_COMPLETED");
        MvcResult restartCompleted = SessionTestSupport.start(mockMvc, scenario.invitationToken());
        assertThat(restartCompleted.getResponse().getStatus()).isEqualTo(409);

        // 10. Audit trail exists — and never contains answer content.
        List<String> actions = auditLogRepository.findAll().stream()
                .map(AuditLog::getAction).toList();
        assertThat(actions).contains("SESSION_CREATED", "SESSION_STARTED",
                "SESSION_STEP_STARTED", "SESSION_ANSWER_SAVED", "SESSION_STEP_SUBMITTED",
                "SESSION_COMPLETED");
        auditLogRepository.findAll().stream()
                .filter(log -> log.getAction().startsWith("SESSION_"))
                .forEach(log -> assertThat(String.valueOf(log.getMetadataJson()))
                        .doesNotContain("selectedOptionIds").doesNotContain("Dependency injection"));
    }

    @Test
    void invalidPayloadsAndForeignQuestionsAreRejected() throws Exception {
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        SessionTestSupport.start(mockMvc, scenario.invitationToken());
        SessionTestSupport.startStep(mockMvc, scenario.invitationToken(), 1);

        // Unknown option id → 422.
        MvcResult badOption = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                1, scenario.qcmQuestion1(), Map.of("selectedOptionIds", List.of("bogus")));
        assertThat(badOption.getResponse().getStatus()).isEqualTo(422);
        assertThat(badOption.getResponse().getContentAsString())
                .contains("INVALID_ANSWER_PAYLOAD");

        // A question from another step of the same session → 404.
        MvcResult foreign = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                1, scenario.qrocQuestion(), Map.of("text", "smuggled"));
        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);
        assertThat(foreign.getResponse().getContentAsString()).contains("QUESTION_NOT_IN_STEP");
    }

    @Test
    void recruiterInspectionShowsProgressWithoutAnswerContent() throws Exception {
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());
        SessionTestSupport.start(mockMvc, scenario.invitationToken());
        JsonNode step1 = body(SessionTestSupport.startStep(mockMvc, scenario.invitationToken(), 1));
        SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(), 1,
                scenario.qcmQuestion1(),
                Map.of("selectedOptionIds", List.of(SessionTestSupport.firstOptionId(step1, 0))));

        MvcResult inspection = JobTestSupport.getJson(mockMvc, scenario.tenant().token(),
                "/api/v1/orgs/" + scenario.tenant().orgId() + "/applications/"
                        + scenario.applicationId() + "/session");
        assertThat(inspection.getResponse().getStatus()).isEqualTo(200);
        JsonNode bodyNode = JobTestSupport.bodyOf(inspection);
        assertThat(bodyNode.get("status").asText()).isEqualTo("IN_PROGRESS");
        assertThat(bodyNode.get("pipelineVersionNo").asInt()).isEqualTo(1);
        assertThat(bodyNode.get("totalSteps").asInt()).isEqualTo(2);
        assertThat(bodyNode.get("steps").get(0).get("answeredCount").asInt()).isEqualTo(1);
        assertThat(bodyNode.toString()).doesNotContain("selectedOptionIds");
    }

    private JsonNode body(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus())
                .as(result.getResponse().getContentAsString())
                .isEqualTo(200);
        return JobTestSupport.bodyOf(result);
    }
}
