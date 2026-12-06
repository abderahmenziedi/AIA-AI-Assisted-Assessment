package com.acadelys.aia.session;

import com.acadelys.aia.candidate.CandidateTestSupport;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.question.QuestionTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Helpers for driving the assessment session runtime in tests. */
public final class SessionTestSupport {

    public static final String RUNTIME = "/api/v1/candidate/sessions/";

    private SessionTestSupport() {
    }

    /** A complete accepted-invitation scenario ready for the runtime. */
    public record Scenario(TenantSession tenant, String jobId, String pipelineId,
            String applicationId, String invitationToken,
            String qcmQuestion1, String qcmQuestion2, String qrocQuestion) {
    }

    /**
     * Recruiter side of the flow: two published QCM questions + one QROC
     * question, a two-step activated pipeline (QCM 600s / QROC 300s), one
     * candidate application and one UNACCEPTED invitation.
     */
    public static Scenario twoStepScenario(MockMvc mockMvc) throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        TenantSession tenant = JobTestSupport.newTenant(mockMvc,
                "session-" + suffix + "@example.com", "Session Owner");
        String orgUrl = "/api/v1/orgs/" + tenant.orgId();

        String skillId = QuestionTestSupport.createSkill(mockMvc, tenant, "Sess " + suffix);
        String qcm1 = QuestionTestSupport.createPublishedQcm(mockMvc, tenant,
                "First QCM question", skillId);
        String qcm2 = QuestionTestSupport.createPublishedQcm(mockMvc, tenant,
                "Second QCM question", skillId);
        String qroc = QuestionTestSupport.createQuestion(mockMvc, tenant, "QROC",
                QuestionTestSupport.qrocContent("Short answer question", skillId));
        QuestionTestSupport.publish(mockMvc, tenant, qroc);

        String jobId = JobTestSupport.createJob(mockMvc, tenant, "Session job " + suffix);
        String pipelineId = JobTestSupport.createPipeline(mockMvc, tenant, jobId, "Session flow");
        String pipelineUrl = orgUrl + "/jobs/" + jobId + "/pipelines/" + pipelineId;

        MvcResult draft = JobTestSupport.putJson(mockMvc, tenant.token(), pipelineUrl + "/draft",
                Map.of("steps", List.of(
                        stepWithQuestions("QCM", "Knowledge check", 600, Map.of(
                                "mode", "FIXED",
                                "questions", List.of(Map.of("questionId", qcm1),
                                        Map.of("questionId", qcm2)))),
                        stepWithQuestions("QROC", "Short answers", 300, Map.of(
                                "mode", "FIXED",
                                "questions", List.of(Map.of("questionId", qroc)))))));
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

        JsonNode application = CandidateTestSupport.addCandidate(mockMvc, tenant, jobId,
                "candidate-" + suffix + "@example.com", "Test Candidate");
        String applicationId = application.get("id").asText();
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, tenant, applicationId, 7);
        String token = CandidateTestSupport.tokenOf(invitation);

        return new Scenario(tenant, jobId, pipelineId, applicationId, token, qcm1, qcm2, qroc);
    }

    public static Map<String, Object> stepWithQuestions(String type, String title,
            int durationSec, Map<String, Object> selection) {
        Map<String, Object> step = new HashMap<>(JobTestSupport.step(type, title, durationSec));
        step.put("questionSelection", selection);
        return step;
    }

    /** Accepts the invitation (must succeed). */
    public static JsonNode accept(MockMvc mockMvc, String token) throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token + "/accept", Map.of());
        if (result.getResponse().getStatus() != 200) {
            throw new AssertionError("Acceptance failed: "
                    + result.getResponse().getContentAsString());
        }
        return JobTestSupport.bodyOf(result);
    }

    public static MvcResult state(MockMvc mockMvc, String token) throws Exception {
        return JobTestSupport.getJson(mockMvc, null, RUNTIME + token);
    }

    public static MvcResult start(MockMvc mockMvc, String token) throws Exception {
        return JobTestSupport.postJson(mockMvc, null, RUNTIME + token + "/start", Map.of());
    }

    public static MvcResult startStep(MockMvc mockMvc, String token, int order) throws Exception {
        return JobTestSupport.postJson(mockMvc, null,
                RUNTIME + token + "/steps/" + order + "/start", Map.of());
    }

    public static MvcResult saveAnswer(MockMvc mockMvc, String token, int order,
            String questionId, Object payload) throws Exception {
        // Anonymous PUT — JobTestSupport.putJson always attaches a bearer
        // header, which the public runtime must not require.
        return mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .put(RUNTIME + token + "/steps/" + order + "/answers/" + questionId)
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content(new com.fasterxml.jackson.databind.ObjectMapper()
                                .writeValueAsString(Map.of("payload", payload))))
                .andReturn();
    }

    public static MvcResult submitStep(MockMvc mockMvc, String token, int order) throws Exception {
        return JobTestSupport.postJson(mockMvc, null,
                RUNTIME + token + "/steps/" + order + "/submit", Map.of());
    }

    public static MvcResult complete(MockMvc mockMvc, String token) throws Exception {
        return JobTestSupport.postJson(mockMvc, null, RUNTIME + token + "/complete", Map.of());
    }

    /** First option id of the question at the given index of the running step. */
    public static String firstOptionId(JsonNode runtimeState, int questionIndex) {
        return runtimeState.get("currentStep").get("questions").get(questionIndex)
                .get("qcm").get("options").get(0).get("id").asText();
    }
}
