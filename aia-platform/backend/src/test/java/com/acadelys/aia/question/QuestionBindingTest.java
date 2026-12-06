package com.acadelys.aia.question;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.HashMap;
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
 * Question ↔ pipeline binding (§24–§27): relational pinning to exact
 * published versions, FIXED/POOL modes, draft-only edits and activation
 * gates. The reproducibility guarantee lives here.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QuestionBindingTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private TenantSession session;
    private String orgUrl;
    private String skillId;
    private String questionId;
    private String jobId;
    private String pipelineId;
    private String pipelineUrl;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "binding-" + System.nanoTime() + "@example.com", "Binding Org");
        orgUrl = "/api/v1/orgs/" + session.orgId();
        skillId = QuestionTestSupport.createSkill(mockMvc, session, "Bind " + System.nanoTime());
        questionId = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Bound question", skillId);
        jobId = JobTestSupport.createJob(mockMvc, session, "Binding job");
        pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "Binding flow");
        pipelineUrl = orgUrl + "/jobs/" + jobId + "/pipelines/" + pipelineId;
    }

    private Map<String, Object> stepWithSelection(Map<String, Object> selection) {
        Map<String, Object> step = new HashMap<>(JobTestSupport.step("QCM", "Quiz", 1800));
        step.put("questionSelection", selection);
        return step;
    }

    private MvcResult saveDraft(List<Map<String, Object>> steps) throws Exception {
        return JobTestSupport.putJson(mockMvc, session.token(), pipelineUrl + "/draft",
                Map.of("steps", steps));
    }

    @Test
    void bindsFixedQuestionsWithPinnedVersions() throws Exception {
        MvcResult saved = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED",
                "questions", List.of(Map.of("questionId", questionId))))));
        assertThat(saved.getResponse().getStatus()).isEqualTo(200);

        JsonNode selection = JobTestSupport.bodyOf(saved)
                .get("draft").get("steps").get(0).get("questionSelection");
        assertThat(selection.get("mode").asText()).isEqualTo("FIXED");
        JsonNode bound = selection.get("questions").get(0);
        assertThat(bound.get("questionId").asText()).isEqualTo(questionId);
        assertThat(bound.get("versionNo").asInt()).isEqualTo(1);
        assertThat(bound.get("title").asText()).isEqualTo("Bound question");
        assertThat(bound.get("type").asText()).isEqualTo("QCM");
        assertThat(bound.get("skills").get(0).asText()).startsWith("Bind ");
    }

    @Test
    void pinnedVersionsSurviveLaterQuestionEdits() throws Exception {
        saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED",
                "questions", List.of(Map.of("questionId", questionId))))));
        JobTestSupport.postJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1/activate", Map.of());

        // The question evolves: draft v2 is created and published.
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/questions/" + questionId + "/versions", Map.of());
        JobTestSupport.patchJson(mockMvc, session.token(),
                orgUrl + "/questions/" + questionId + "/versions/2",
                Map.of("content", QuestionTestSupport.qcmContent("Rewritten question", skillId)));
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/questions/" + questionId + "/versions/2/publish", Map.of());

        // The ACTIVE pipeline still pins version 1 — reproducibility.
        JsonNode active = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1"));
        JsonNode bound = active.get("steps").get(0).get("questionSelection").get("questions").get(0);
        assertThat(bound.get("versionNo").asInt()).isEqualTo(1);
        assertThat(bound.get("title").asText()).isEqualTo("Bound question");

        // A NEW draft save without explicit version pins the new current (v2).
        MvcResult newDraft = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED",
                "questions", List.of(Map.of("questionId", questionId))))));
        JsonNode draftBound = JobTestSupport.bodyOf(newDraft)
                .get("draft").get("steps").get(0).get("questionSelection").get("questions").get(0);
        assertThat(draftBound.get("versionNo").asInt()).isEqualTo(2);

        // An explicit versionNo keeps the historical pin.
        MvcResult repinned = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED",
                "questions", List.of(Map.of("questionId", questionId, "versionNo", 1))))));
        JsonNode repinnedBound = JobTestSupport.bodyOf(repinned)
                .get("draft").get("steps").get(0).get("questionSelection").get("questions").get(0);
        assertThat(repinnedBound.get("versionNo").asInt()).isEqualTo(1);
    }

    @Test
    void supportsDeterministicPools() throws Exception {
        String second = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Second pool question", skillId);
        String third = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Third pool question", skillId);

        MvcResult saved = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "POOL",
                "poolSize", 2,
                "questions", List.of(Map.of("questionId", questionId),
                        Map.of("questionId", second), Map.of("questionId", third))))));
        assertThat(saved.getResponse().getStatus()).isEqualTo(200);
        JsonNode selection = JobTestSupport.bodyOf(saved)
                .get("draft").get("steps").get(0).get("questionSelection");
        assertThat(selection.get("mode").asText()).isEqualTo("POOL");
        assertThat(selection.get("poolSize").asInt()).isEqualTo(2);
        assertThat(selection.get("questions")).hasSize(3);

        // Draw size larger than the pool is rejected.
        MvcResult tooLarge = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "POOL",
                "poolSize", 5,
                "questions", List.of(Map.of("questionId", questionId))))));
        assertThat(tooLarge.getResponse().getStatus()).isEqualTo(422);
        assertThat(tooLarge.getResponse().getContentAsString())
                .contains("INVALID_QUESTION_BINDING");
    }

    @Test
    void rejectsInvalidBindings() throws Exception {
        // Unpublished question (draft only).
        String draftOnly = QuestionTestSupport.createQuestion(mockMvc, session, "QCM",
                QuestionTestSupport.qcmContent("Never published", skillId));
        MvcResult unpublished = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED", "questions", List.of(Map.of("questionId", draftOnly))))));
        assertThat(unpublished.getResponse().getStatus()).isEqualTo(422);
        assertThat(unpublished.getResponse().getContentAsString()).contains("NOT_PUBLISHED");

        // Archived question.
        String archived = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Archived question", skillId);
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/questions/" + archived + "/archive", Map.of());
        MvcResult archivedBind = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED", "questions", List.of(Map.of("questionId", archived))))));
        assertThat(archivedBind.getResponse().getStatus()).isEqualTo(422);
        assertThat(archivedBind.getResponse().getContentAsString()).contains("ARCHIVED");

        // Duplicate references.
        MvcResult duplicate = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED", "questions", List.of(Map.of("questionId", questionId),
                        Map.of("questionId", questionId))))));
        assertThat(duplicate.getResponse().getStatus()).isEqualTo(422);

        // A draft version cannot be pinned explicitly.
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/questions/" + questionId + "/versions", Map.of());
        MvcResult draftPin = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED",
                "questions", List.of(Map.of("questionId", questionId, "versionNo", 2))))));
        assertThat(draftPin.getResponse().getStatus()).isEqualTo(422);
        assertThat(draftPin.getResponse().getContentAsString()).contains("DRAFT");
    }

    @Test
    void crossOrganizationQuestionsCannotBeBound() throws Exception {
        TenantSession victim = JobTestSupport.newTenant(mockMvc,
                "binding-victim-" + System.nanoTime() + "@example.com", "Binding Victim");
        String victimSkill = QuestionTestSupport.createSkill(mockMvc, victim, "Victim skill");
        String victimQuestion = QuestionTestSupport.createPublishedQcm(mockMvc, victim,
                "Victim question", victimSkill);

        MvcResult result = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED", "questions", List.of(Map.of("questionId", victimQuestion))))));
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(result.getResponse().getContentAsString()).contains("UNKNOWN");
    }

    @Test
    void archivedBoundQuestionsBlockActivation() throws Exception {
        saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED", "questions", List.of(Map.of("questionId", questionId))))));
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/questions/" + questionId + "/archive", Map.of());

        MvcResult activate = JobTestSupport.postJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1/activate", Map.of());
        assertThat(activate.getResponse().getStatus()).isEqualTo(422);
        assertThat(activate.getResponse().getContentAsString()).contains("QUESTION_ARCHIVED");
    }

    @Test
    void activePipelineBindingsAreImmutableAndEditsFlowThroughANewDraft() throws Exception {
        saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED", "questions", List.of(Map.of("questionId", questionId))))));
        JobTestSupport.postJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1/activate", Map.of());

        // Changing the selection creates draft v2; v1 stays untouched.
        String second = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Replacement question", skillId);
        MvcResult saved = saveDraft(List.of(stepWithSelection(Map.of(
                "mode", "FIXED", "questions", List.of(Map.of("questionId", second))))));
        JsonNode body = JobTestSupport.bodyOf(saved);
        assertThat(body.get("draftVersionNo").asInt()).isEqualTo(2);
        assertThat(body.get("activeVersionNo").asInt()).isEqualTo(1);

        JsonNode v1 = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1"));
        assertThat(v1.get("steps").get(0).get("questionSelection").get("questions").get(0)
                .get("questionId").asText()).isEqualTo(questionId);

        // Audit trail: bound + removed events with server-side actor.
        List<AuditLog> logs = auditLogRepository.findAll().stream()
                .filter(log -> pipelineId.equals(log.getEntityId())).toList();
        assertThat(logs).extracting(AuditLog::getAction)
                .contains("QUESTION_BOUND_TO_PIPELINE", "QUESTION_REMOVED_FROM_PIPELINE");
    }
}
