package com.acadelys.aia.question;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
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
 * Question bank CRUD, all five type editors' validation, lifecycle and the
 * paginated/filterable bank search.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QuestionApiTest {

    @Autowired
    private MockMvc mockMvc;

    private TenantSession session;
    private String questionsUrl;
    private String skillId;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "question-api-" + System.nanoTime() + "@example.com", "Question Api");
        questionsUrl = "/api/v1/orgs/" + session.orgId() + "/questions";
        skillId = QuestionTestSupport.createSkill(mockMvc, session, "Java " + System.nanoTime());
    }

    @Test
    void createsAQcmQuestionWithDraftVersionOne() throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(), questionsUrl, Map.of(
                "type", "QCM",
                "antiCheatLevel", "HIGH",
                "tags", List.of("Spring Boot", "backend"),
                "content", QuestionTestSupport.qcmContent("What is Spring's core?", skillId)));

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        JsonNode body = JobTestSupport.bodyOf(result);
        assertThat(body.get("lifecycle").asText()).isEqualTo("DRAFT");
        assertThat(body.get("antiCheatLevel").asText()).isEqualTo("HIGH");
        assertThat(body.get("draftVersionNo").asInt()).isEqualTo(1);
        assertThat(body.get("currentVersionNo").isNull()).isTrue();
        // Tags are normalized slugs.
        assertThat(body.get("tags")).extracting(JsonNode::asText)
                .containsExactly("backend", "spring-boot");
        // Recruiter view includes the answer key and generated option ids.
        JsonNode qcm = body.get("draft").get("qcm");
        assertThat(qcm.get("options")).hasSize(3);
        assertThat(qcm.get("options").get(0).get("id").asText()).isEqualTo("o1");
        assertThat(qcm.get("correctOptionIds").get(0).asText()).isEqualTo("o1");
        assertThat(body.get("draft").get("skills").get(0).get("weight").asDouble()).isEqualTo(1.0);
        // No internal identifiers leak.
        assertThat(body.has("orgId")).isFalse();
        assertThat(body.get("id").asText()).hasSize(26);
    }

    @Test
    void supportsAllFiveTypesEndToEnd() throws Exception {
        String qcm = QuestionTestSupport.createQuestion(mockMvc, session, "QCM",
                QuestionTestSupport.qcmContent("QCM item", skillId));
        String qroc = QuestionTestSupport.createQuestion(mockMvc, session, "QROC",
                QuestionTestSupport.qrocContent("QROC item", skillId));
        String code = QuestionTestSupport.createQuestion(mockMvc, session, "CODE",
                QuestionTestSupport.codeContent("CODE item", skillId));
        String debug = QuestionTestSupport.createQuestion(mockMvc, session, "DEBUG",
                QuestionTestSupport.debugContent("DEBUG item", skillId));
        String design = QuestionTestSupport.createQuestion(mockMvc, session, "SYSTEM_DESIGN",
                QuestionTestSupport.systemDesignContent("DESIGN item", skillId));

        for (String id : List.of(qcm, qroc, code, debug, design)) {
            QuestionTestSupport.publish(mockMvc, session, id);
        }

        JsonNode codeDetail = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc,
                session.token(), questionsUrl + "/" + code));
        assertThat(codeDetail.get("lifecycle").asText()).isEqualTo("ACTIVE");
        assertThat(codeDetail.get("current").get("codeTasks").get(0).get("language").asText())
                .isEqualTo("JAVA");
        assertThat(codeDetail.get("current").get("codeTasks").get(0).get("timeLimitSec").asInt())
                .isEqualTo(10);

        JsonNode designDetail = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc,
                session.token(), questionsUrl + "/" + design));
        assertThat(designDetail.get("current").get("systemDesign").get("requirements")).hasSize(2);
        assertThat(designDetail.get("current").get("systemDesign").get("submissionTypes"))
                .extracting(JsonNode::asText).containsExactly("DIAGRAM", "DOCUMENT");
    }

    @Test
    void rejectsContentBlocksOfAnotherType() throws Exception {
        Map<String, Object> content = QuestionTestSupport.codeContent("Wrong block", skillId);
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(), questionsUrl,
                Map.of("type", "QCM", "content", content));
        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(result.getResponse().getContentAsString()).contains("TYPE_MISMATCH");
    }

    @Test
    void validatesQcmStructure() throws Exception {
        // Correct index out of range.
        Map<String, Object> badIndex = QuestionTestSupport.qcmContent("Bad index", skillId);
        badIndex.put("qcm", Map.of("mode", "SINGLE",
                "options", List.of(Map.of("text", "A"), Map.of("text", "B")),
                "correctOptions", List.of(5)));
        assertThat(JobTestSupport.postJson(mockMvc, session.token(), questionsUrl,
                Map.of("type", "QCM", "content", badIndex)).getResponse().getStatus())
                .isEqualTo(422);

        // Duplicate options.
        Map<String, Object> duplicate = QuestionTestSupport.qcmContent("Dup options", skillId);
        duplicate.put("qcm", Map.of("mode", "SINGLE",
                "options", List.of(Map.of("text", "Same"), Map.of("text", "same ")),
                "correctOptions", List.of(0)));
        assertThat(JobTestSupport.postJson(mockMvc, session.token(), questionsUrl,
                Map.of("type", "QCM", "content", duplicate)).getResponse().getStatus())
                .isEqualTo(422);

        // Single-choice with two correct options.
        Map<String, Object> twoCorrect = QuestionTestSupport.qcmContent("Two correct", skillId);
        twoCorrect.put("qcm", Map.of("mode", "SINGLE",
                "options", List.of(Map.of("text", "A"), Map.of("text", "B")),
                "correctOptions", List.of(0, 1)));
        assertThat(JobTestSupport.postJson(mockMvc, session.token(), questionsUrl,
                Map.of("type", "QCM", "content", twoCorrect)).getResponse().getStatus())
                .isEqualTo(422);
    }

    @Test
    void validatesSkillWeights() throws Exception {
        String secondSkill = QuestionTestSupport.createSkill(mockMvc, session,
                "SQL " + System.nanoTime());

        // Sum != 1.
        Map<String, Object> badSum = QuestionTestSupport.qcmContent("Bad weights", null);
        badSum.put("skills", List.of(
                Map.of("skillId", skillId, "weight", 0.5),
                Map.of("skillId", secondSkill, "weight", 0.6)));
        MvcResult sum = JobTestSupport.postJson(mockMvc, session.token(), questionsUrl,
                Map.of("type", "QCM", "content", badSum));
        assertThat(sum.getResponse().getStatus()).isEqualTo(422);
        assertThat(sum.getResponse().getContentAsString()).contains("WEIGHT_SUM");

        // Unknown skill id.
        Map<String, Object> unknown = QuestionTestSupport.qcmContent("Unknown skill", null);
        unknown.put("skills", List.of(Map.of("skillId", "01ZZZZZZZZZZZZZZZZZZZZZZZZ", "weight", 1)));
        assertThat(JobTestSupport.postJson(mockMvc, session.token(), questionsUrl,
                Map.of("type", "QCM", "content", unknown)).getResponse().getStatus())
                .isEqualTo(422);
    }

    @Test
    void refusesPublishingIncompleteContent() throws Exception {
        // QCM without any correct option.
        Map<String, Object> noCorrect = QuestionTestSupport.qcmContent("No correct", skillId);
        noCorrect.put("qcm", Map.of("mode", "MULTIPLE",
                "options", List.of(Map.of("text", "A"), Map.of("text", "B")),
                "correctOptions", List.of()));
        String qcmId = QuestionTestSupport.createQuestion(mockMvc, session, "QCM", noCorrect);
        MvcResult qcmPublish = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + qcmId + "/publish", Map.of());
        assertThat(qcmPublish.getResponse().getStatus()).isEqualTo(422);
        assertThat(qcmPublish.getResponse().getContentAsString())
                .contains("QUESTION_NOT_PUBLISHABLE");

        // CODE without a test bundle reference.
        Map<String, Object> noTests = QuestionTestSupport.codeContent("No tests", skillId);
        noTests.put("codeTasks", List.of(Map.of("language", "JAVA", "starterCode", "class A {}")));
        String codeId = QuestionTestSupport.createQuestion(mockMvc, session, "CODE", noTests);
        assertThat(JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + codeId + "/publish", Map.of()).getResponse().getStatus())
                .isEqualTo(422);

        // Question without skill mapping (architecture invariant).
        Map<String, Object> noSkills = QuestionTestSupport.qcmContent("No skills", null);
        String noSkillsId = QuestionTestSupport.createQuestion(mockMvc, session, "QCM", noSkills);
        assertThat(JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + noSkillsId + "/publish", Map.of()).getResponse().getStatus())
                .isEqualTo(422);
    }

    @Test
    void searchesAndFiltersTheBank() throws Exception {
        String otherSkill = QuestionTestSupport.createSkill(mockMvc, session,
                "Angular " + System.nanoTime());
        String qcmId = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Spring IoC basics", skillId);
        JobTestSupport.patchJson(mockMvc, session.token(), questionsUrl + "/" + qcmId,
                Map.of("tags", List.of("spring", "backend")));

        Map<String, Object> hard = QuestionTestSupport.qrocContent("Angular signals", otherSkill);
        hard.put("difficulty", 4);
        String qrocId = QuestionTestSupport.createQuestion(mockMvc, session, "QROC", hard);

        // Type filter.
        JsonNode byType = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "?type=QROC"));
        assertThat(byType.get("items")).hasSize(1);
        assertThat(byType.get("items").get(0).get("id").asText()).isEqualTo(qrocId);

        // Difficulty filter.
        JsonNode byDifficulty = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc,
                session.token(), questionsUrl + "?difficulty=4"));
        assertThat(byDifficulty.get("items")).hasSize(1);

        // Skill filter.
        JsonNode bySkill = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "?skillId=" + skillId));
        assertThat(bySkill.get("items")).hasSize(1);
        assertThat(bySkill.get("items").get(0).get("id").asText()).isEqualTo(qcmId);

        // Tag filter (normalized).
        JsonNode byTag = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "?tag=Spring"));
        assertThat(byTag.get("items")).hasSize(1);

        // Text search on the latest title.
        JsonNode byText = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "?q=signals"));
        assertThat(byText.get("items")).hasSize(1);

        // Lifecycle filter.
        JsonNode active = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "?status=ACTIVE"));
        assertThat(active.get("items")).hasSize(1);
        assertThat(active.get("items").get(0).get("lifecycle").asText()).isEqualTo("ACTIVE");

        // Pagination envelope.
        JsonNode page = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "?page=0&size=1"));
        assertThat(page.get("items")).hasSize(1);
        assertThat(page.get("totalItems").asLong()).isEqualTo(2);
        assertThat(page.get("totalPages").asInt()).isEqualTo(2);
    }

    @Test
    void archiveIsReversibleAndBlocksMutations() throws Exception {
        String id = QuestionTestSupport.createPublishedQcm(mockMvc, session, "To archive", skillId);

        MvcResult archived = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/archive", Map.of());
        assertThat(archived.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(archived).get("lifecycle").asText()).isEqualTo("ARCHIVED");

        // Hidden from the default list, visible with status=ARCHIVED.
        JsonNode defaultList = JobTestSupport.bodyOf(
                JobTestSupport.getJson(mockMvc, session.token(), questionsUrl));
        assertThat(defaultList.get("items")).isEmpty();
        JsonNode archivedList = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc,
                session.token(), questionsUrl + "?status=ARCHIVED"));
        assertThat(archivedList.get("items")).hasSize(1);

        // Read stays possible (history is evidence); mutations are rejected.
        assertThat(JobTestSupport.getJson(mockMvc, session.token(), questionsUrl + "/" + id)
                .getResponse().getStatus()).isEqualTo(200);
        MvcResult mutate = JobTestSupport.patchJson(mockMvc, session.token(),
                questionsUrl + "/" + id, Map.of("antiCheatLevel", "LOW"));
        assertThat(mutate.getResponse().getStatus()).isEqualTo(409);

        MvcResult restored = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/restore", Map.of());
        assertThat(JobTestSupport.bodyOf(restored).get("lifecycle").asText()).isEqualTo("ACTIVE");
    }
}
