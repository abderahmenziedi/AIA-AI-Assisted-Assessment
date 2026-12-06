package com.acadelys.aia.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.execution.api.ExecutionMessages;
import com.acadelys.aia.execution.api.ExecutionMessages.ExecutionRequestV1;
import com.acadelys.aia.execution.api.ExecutionMessages.ExecutionResultV1;
import com.acadelys.aia.execution.api.ExecutionMessages.TestCaseResult;
import com.acadelys.aia.execution.api.ExecutionMessages.TestSummary;
import com.acadelys.aia.execution.application.CodeRunService;
import com.acadelys.aia.execution.application.CodeRunSweeper;
import com.acadelys.aia.infrastructure.storage.ObjectStorageException;
import com.acadelys.aia.infrastructure.storage.ObjectStoragePort;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.question.QuestionTestSupport;
import com.acadelys.aia.session.SessionTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Code execution orchestration (P8): authorization through the session
 * runtime, run policy (one in-flight run, cooldown, bounded budget),
 * language gating, result ingestion (idempotent + sanitized), ownership
 * isolation and fail-closed behavior when infrastructure is down.
 *
 * <p>The broker and object storage are mocked at the port boundary — the
 * real end-to-end path through RabbitMQ/MinIO/Docker is exercised by the
 * live validation script against the composed stack.</p>
 */
@SpringBootTest(properties = {
        "aia.execution.cooldown-sec=1",
        "aia.execution.max-runs-per-question=2",
        "aia.execution.stuck-run-ttl-sec=0",
        "aia.execution.supported-languages=JAVA"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CodeExecutionTest {

    private static final String RUNTIME = "/api/v1/candidate/sessions/";
    private static final String SOURCE = "public int sum(int[] xs) { int s = 0; "
            + "for (int x : xs) s += x; return s; }";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private CodeRunService codeRunService;

    @Autowired
    private CodeRunSweeper codeRunSweeper;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @MockitoBean
    private ObjectStoragePort objectStorage;

    @MockitoBean
    private RabbitTemplate rabbitTemplate;

    /** One accepted candidate session in a CODE(JAVA) + DEBUG(PYTHON) flow. */
    private record CodeScenario(TenantSession tenant, String token, String javaQuestion,
            String pythonQuestion) {
    }

    // ------------------------------------------------------------------
    // Happy path: queueing, publishing, answer persistence, privacy
    // ------------------------------------------------------------------

    @Test
    void runIsQueuedPublishedAndTheSourceBecomesTheSavedAnswer() throws Exception {
        CodeScenario scenario = startedCodeScenario();

        MvcResult created = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
        assertThat(created.getResponse().getStatus()).isEqualTo(202);
        JsonNode run = JobTestSupport.bodyOf(created);
        assertThat(run.get("status").asText()).isEqualTo("QUEUED");
        assertThat(run.get("terminal").asBoolean()).isFalse();
        String runId = run.get("runId").asText();
        assertThat(runId).isNotBlank();

        // The source was staged in object storage under the run's key.
        verify(objectStorage).putObject(anyString(), startsWith("runs/" + runId), any(),
                anyString());

        // The published job carries references and limits only — never the
        // source text, candidate identity or internal ids.
        ArgumentCaptor<Object> messageCaptor = ArgumentCaptor.forClass(Object.class);
        verify(rabbitTemplate).convertAndSend(anyString(), eq("aia.execution.request"),
                messageCaptor.capture());
        ExecutionRequestV1 request = (ExecutionRequestV1) messageCaptor.getValue();
        assertThat(request.version()).isEqualTo(ExecutionMessages.VERSION);
        assertThat(request.runId()).isEqualTo(runId);
        assertThat(request.language()).isEqualTo("JAVA");
        assertThat(request.testBundleKey()).isEqualTo("question-tests/sum-java-v1.zip");
        assertThat(request.timeLimitSec()).isEqualTo(10);
        assertThat(request.memoryLimitMb()).isEqualTo(256);

        // The exact submitted source is now the saved answer (idempotent
        // upsert — the run and the answer can never diverge).
        JsonNode state = JobTestSupport.bodyOf(SessionTestSupport.state(mockMvc,
                scenario.token()));
        JsonNode answer = state.get("currentStep").get("questions").get(0).get("answer");
        assertThat(answer.get("payload").get("code").asText()).isEqualTo(SOURCE);
        assertThat(answer.get("payload").get("language").asText()).isEqualTo("JAVA");

        // History: one run used, budget of 2 → 1 remaining. The candidate
        // view never leaks bundle refs or storage keys.
        MvcResult history = listRuns(scenario.token(), scenario.javaQuestion());
        JsonNode list = JobTestSupport.bodyOf(history);
        assertThat(list.get("runs")).hasSize(1);
        assertThat(list.get("remainingRuns").asInt()).isEqualTo(1);
        assertThat(history.getResponse().getContentAsString())
                .doesNotContain("question-tests")
                .doesNotContain("sourceObjectKey")
                .doesNotContain("runs/" + runId);

        assertThat(auditActions()).contains("CODE_RUN_REQUESTED");
    }

    // ------------------------------------------------------------------
    // Run policy: one in-flight run, cooldown, bounded budget
    // ------------------------------------------------------------------

    @Test
    void secondRunWhileTheFirstIsStillInFlightIsRejected() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);

        MvcResult second = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        assertThat(second.getResponse().getContentAsString()).contains("RUN_IN_PROGRESS");
    }

    @Test
    void cooldownAppliesBetweenConsecutiveRuns() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        String runId = runIdOf(postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE));
        codeRunService.ingestResult(terminalResult(runId, "COMPLETED", null));

        // Immediately again: the previous run is terminal but too recent.
        MvcResult tooSoon = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
        assertThat(tooSoon.getResponse().getStatus()).isEqualTo(429);
        assertThat(tooSoon.getResponse().getContentAsString()).contains("RUN_COOLDOWN");
    }

    @Test
    void runBudgetPerQuestionIsBounded() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        for (int attempt = 1; attempt <= 2; attempt++) {
            MvcResult created = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
            assertThat(created.getResponse().getStatus()).isEqualTo(202);
            codeRunService.ingestResult(terminalResult(runIdOf(created), "COMPLETED", null));
            Thread.sleep(1100); // clear the 1s test cooldown
        }

        MvcResult third = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
        assertThat(third.getResponse().getStatus()).isEqualTo(409);
        assertThat(third.getResponse().getContentAsString()).contains("RUN_LIMIT_EXCEEDED");
        assertThat(JobTestSupport.bodyOf(listRuns(scenario.token(), scenario.javaQuestion()))
                .get("remainingRuns").asInt()).isZero();
    }

    // ------------------------------------------------------------------
    // Language gating
    // ------------------------------------------------------------------

    @Test
    void languagesAreValidatedAgainstTheQuestionAndTheDeployedRunner() throws Exception {
        CodeScenario scenario = startedCodeScenario();

        // PYTHON is not a task of the JAVA question → payload-level 422.
        MvcResult wrongLanguage = postRun(scenario.token(), scenario.javaQuestion(), "PYTHON",
                "print(1)");
        assertThat(wrongLanguage.getResponse().getStatus()).isEqualTo(422);
        assertThat(wrongLanguage.getResponse().getContentAsString())
                .contains("INVALID_ANSWER_PAYLOAD");

        // Move to step 2 (PYTHON debug question). The question offers the
        // language, but this deployment only executes JAVA → rejected
        // upfront instead of queueing a doomed job.
        SessionTestSupport.submitStep(mockMvc, scenario.token(), 1);
        SessionTestSupport.startStep(mockMvc, scenario.token(), 2);
        MvcResult unsupported = JobTestSupport.postJson(mockMvc, null,
                RUNTIME + scenario.token() + "/steps/2/code-runs",
                Map.of("questionId", scenario.pythonQuestion(), "language", "PYTHON",
                        "sourceCode", "def mean(xs):\n    return sum(xs) / len(xs)"));
        assertThat(unsupported.getResponse().getStatus()).isEqualTo(422);
        assertThat(unsupported.getResponse().getContentAsString())
                .contains("EXECUTION_UNAVAILABLE");
    }

    @Test
    void submittedStepsNoLongerAcceptRuns() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        SessionTestSupport.submitStep(mockMvc, scenario.token(), 1);

        MvcResult late = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
        assertThat(late.getResponse().getStatus()).isEqualTo(409);
        assertThat(late.getResponse().getContentAsString()).contains("STEP_NOT_ACTIVE");
    }

    // ------------------------------------------------------------------
    // Result ingestion: mapping, sanitization, idempotency
    // ------------------------------------------------------------------

    @Test
    void resultsAreIngestedSanitizedAndIdempotent() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        String runId = runIdOf(postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE));

        // RUNNING progress marker.
        codeRunService.ingestResult(new ExecutionResultV1(1, runId, "RUNNING", null, null,
                null, null, null, null, null, null));
        JsonNode running = JobTestSupport.bodyOf(getRun(scenario.token(), runId));
        assertThat(running.get("status").asText()).isEqualTo("RUNNING");
        assertThat(running.get("terminal").asBoolean()).isFalse();
        assertThat(running.get("startedAt").isNull()).isFalse();

        // Terminal outcome: visible cases + aggregate hidden counters only.
        TestSummary tests = new TestSummary(4, 2, 2, 2, 1, List.of(
                new TestCaseResult("sums positives", true, null, 12),
                new TestCaseResult("sums negatives", false, "expected -3 but got 3", 9)));
        codeRunService.ingestResult(new ExecutionResultV1(1, runId, "TEST_FAILURE",
                "TEST_FAILURE", null, tests, 850, 51200, null, "runs/" + runId + "/log.txt",
                null));

        MvcResult terminal = getRun(scenario.token(), runId);
        JsonNode failed = JobTestSupport.bodyOf(terminal);
        assertThat(failed.get("status").asText()).isEqualTo("TEST_FAILURE");
        assertThat(failed.get("terminal").asBoolean()).isTrue();
        assertThat(failed.get("durationMs").asInt()).isEqualTo(850);
        assertThat(failed.get("tests").get("total").asInt()).isEqualTo(4);
        assertThat(failed.get("tests").get("hiddenTotal").asInt()).isEqualTo(2);
        assertThat(failed.get("tests").get("hiddenPassed").asInt()).isEqualTo(1);
        assertThat(failed.get("tests").get("cases")).hasSize(2);
        assertThat(failed.get("tests").get("cases").get(1).get("message").asText())
                .isEqualTo("expected -3 but got 3");
        // The internal log key never reaches the candidate.
        assertThat(terminal.getResponse().getContentAsString()).doesNotContain("log.txt");

        // A duplicate / late message updates nothing (conditional update).
        codeRunService.ingestResult(terminalResult(runId, "COMPLETED", null));
        assertThat(JobTestSupport.bodyOf(getRun(scenario.token(), runId))
                .get("status").asText()).isEqualTo("TEST_FAILURE");

        assertThat(auditActions()).contains("CODE_RUN_COMPLETED");
    }

    @Test
    void unknownRunnerStatusesMapToSystemError() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        String runId = runIdOf(postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE));

        codeRunService.ingestResult(terminalResult(runId, "SOMETHING_NEW", null));

        JsonNode run = JobTestSupport.bodyOf(getRun(scenario.token(), runId));
        assertThat(run.get("status").asText()).isEqualTo("SYSTEM_ERROR");
        assertThat(run.get("message").asText()).isNotBlank();
    }

    // ------------------------------------------------------------------
    // Ownership & tenant isolation
    // ------------------------------------------------------------------

    @Test
    void runsAreInvisibleToOtherSessions() throws Exception {
        CodeScenario owner = startedCodeScenario();
        CodeScenario other = startedCodeScenario();
        String runId = runIdOf(postRun(owner.token(), owner.javaQuestion(), "JAVA", SOURCE));

        // Another candidate (another tenant) polling the same run id gets a
        // neutral 404 — no existence hints across sessions.
        MvcResult foreign = getRun(other.token(), runId);
        assertThat(foreign.getResponse().getStatus()).isEqualTo(404);

        // And their own history is untouched.
        assertThat(JobTestSupport.bodyOf(listRuns(other.token(), other.javaQuestion()))
                .get("runs")).isEmpty();
    }

    // ------------------------------------------------------------------
    // Infrastructure failures fail closed (and the sweeper safety net)
    // ------------------------------------------------------------------

    @Test
    void brokerOutageFailsClosedAndMarksTheRunSystemError() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        doThrow(new AmqpException("broker down")).when(rabbitTemplate)
                .convertAndSend(anyString(), anyString(), (Object) any());

        MvcResult refused = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
        assertThat(refused.getResponse().getStatus()).isEqualTo(503);
        assertThat(refused.getResponse().getContentAsString()).contains("EXECUTION_UNAVAILABLE");

        // The run exists as SYSTEM_ERROR — an honest record, never a
        // candidate stuck on a spinner.
        JsonNode list = JobTestSupport.bodyOf(listRuns(scenario.token(), scenario.javaQuestion()));
        assertThat(list.get("runs")).hasSize(1);
        assertThat(list.get("runs").get(0).get("status").asText()).isEqualTo("SYSTEM_ERROR");
    }

    @Test
    void storageOutageFailsClosedWithoutARunRecord() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        doThrow(new ObjectStorageException("storage down", null)).when(objectStorage)
                .putObject(anyString(), anyString(), any(), anyString());

        MvcResult refused = postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE);
        assertThat(refused.getResponse().getStatus()).isEqualTo(503);

        // Nothing was queued: the budget is intact for a retry.
        JsonNode list = JobTestSupport.bodyOf(listRuns(scenario.token(), scenario.javaQuestion()));
        assertThat(list.get("runs")).isEmpty();
        assertThat(list.get("remainingRuns").asInt()).isEqualTo(2);
    }

    @Test
    void stuckRunsAreSweptToSystemError() throws Exception {
        CodeScenario scenario = startedCodeScenario();
        String runId = runIdOf(postRun(scenario.token(), scenario.javaQuestion(), "JAVA", SOURCE));

        Thread.sleep(50); // TTL is 0 in this profile — age past the cutoff
        codeRunSweeper.sweepStuckRuns();

        JsonNode swept = JobTestSupport.bodyOf(getRun(scenario.token(), runId));
        assertThat(swept.get("status").asText()).isEqualTo("SYSTEM_ERROR");
        assertThat(swept.get("terminal").asBoolean()).isTrue();
        assertThat(swept.get("message").asText()).contains("run again");
    }

    // ------------------------------------------------------------------
    // Plumbing
    // ------------------------------------------------------------------

    /** Recruiter setup + acceptance + start + step 1 running. */
    private CodeScenario startedCodeScenario() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        TenantSession tenant = JobTestSupport.newTenant(mockMvc,
                "exec-" + suffix + "@example.com", "Exec Owner");

        String skillId = QuestionTestSupport.createSkill(mockMvc, tenant, "Exec " + suffix);
        String javaQuestion = QuestionTestSupport.createQuestion(mockMvc, tenant, "CODE",
                QuestionTestSupport.codeContent("Sum an array", skillId));
        QuestionTestSupport.publish(mockMvc, tenant, javaQuestion);
        String pythonQuestion = QuestionTestSupport.createQuestion(mockMvc, tenant, "DEBUG",
                QuestionTestSupport.debugContent("Fix the mean", skillId));
        QuestionTestSupport.publish(mockMvc, tenant, pythonQuestion);

        String jobId = JobTestSupport.createJob(mockMvc, tenant, "Exec job " + suffix);
        String pipelineId = JobTestSupport.createPipeline(mockMvc, tenant, jobId, "Exec flow");
        String pipelineUrl = "/api/v1/orgs/" + tenant.orgId() + "/jobs/" + jobId
                + "/pipelines/" + pipelineId;
        MvcResult draft = JobTestSupport.putJson(mockMvc, tenant.token(), pipelineUrl + "/draft",
                Map.of("steps", List.of(
                        SessionTestSupport.stepWithQuestions("CODE", "Coding exercise", 1800,
                                Map.of("mode", "FIXED", "questions",
                                        List.of(Map.of("questionId", javaQuestion)))),
                        SessionTestSupport.stepWithQuestions("DEBUG", "Debug exercise", 1800,
                                Map.of("mode", "FIXED", "questions",
                                        List.of(Map.of("questionId", pythonQuestion)))))));
        if (draft.getResponse().getStatus() != 200) {
            throw new AssertionError("Draft save failed: "
                    + draft.getResponse().getContentAsString());
        }
        MvcResult activate = JobTestSupport.postJson(mockMvc, tenant.token(),
                pipelineUrl + "/versions/1/activate", Map.of());
        if (activate.getResponse().getStatus() != 200) {
            throw new AssertionError("Activation failed: "
                    + activate.getResponse().getContentAsString());
        }

        JsonNode application = com.acadelys.aia.candidate.CandidateTestSupport.addCandidate(
                mockMvc, tenant, jobId, "exec-cand-" + suffix + "@example.com", "Exec Candidate");
        JsonNode invitation = com.acadelys.aia.candidate.CandidateTestSupport.invite(mockMvc,
                tenant, application.get("id").asText(), 7);
        String token = com.acadelys.aia.candidate.CandidateTestSupport.tokenOf(invitation);

        SessionTestSupport.accept(mockMvc, token);
        SessionTestSupport.start(mockMvc, token);
        SessionTestSupport.startStep(mockMvc, token, 1);
        return new CodeScenario(tenant, token, javaQuestion, pythonQuestion);
    }

    private MvcResult postRun(String token, String questionId, String language,
            String sourceCode) throws Exception {
        return JobTestSupport.postJson(mockMvc, null,
                RUNTIME + token + "/steps/1/code-runs",
                Map.of("questionId", questionId, "language", language,
                        "sourceCode", sourceCode));
    }

    private MvcResult getRun(String token, String runId) throws Exception {
        return JobTestSupport.getJson(mockMvc, null,
                RUNTIME + token + "/steps/1/code-runs/" + runId);
    }

    private MvcResult listRuns(String token, String questionId) throws Exception {
        return JobTestSupport.getJson(mockMvc, null,
                RUNTIME + token + "/steps/1/code-runs?questionId=" + questionId);
    }

    private static String runIdOf(MvcResult created) throws Exception {
        if (created.getResponse().getStatus() != 202) {
            throw new AssertionError("Run request failed: "
                    + created.getResponse().getContentAsString());
        }
        return JobTestSupport.bodyOf(created).get("runId").asText();
    }

    private static ExecutionResultV1 terminalResult(String runId, String status, String message) {
        return new ExecutionResultV1(1, runId, status, status, null, null, 100, 1024, message,
                null, null);
    }

    private List<String> auditActions() {
        return auditLogRepository.findAll().stream().map(AuditLog::getAction).toList();
    }
}
