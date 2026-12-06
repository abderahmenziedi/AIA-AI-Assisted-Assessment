package com.acadelys.aia.question;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.ai.application.LlmPort;
import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * AI-generated question variants (B5): one new standalone DRAFT head per
 * request, same type and same skills as the source, linked once through
 * {@code variant_of_id}. The LLM port is stubbed at the boundary; tests
 * prove the wiring (parse → validate → persist → audit), type coverage and
 * the fail-closed error paths.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QuestionVariantTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @MockitoBean
    private LlmPort llmPort;

    private TenantSession session;
    private String questionsUrl;
    private String skillId;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "question-variant-" + System.nanoTime() + "@example.com", "Variant Org");
        questionsUrl = "/api/v1/orgs/" + session.orgId() + "/questions";
        skillId = QuestionTestSupport.createSkill(mockMvc, session, "Variant " + System.nanoTime());
    }

    // ------------------------------------------------------------------
    // Happy paths: linked DRAFT of the same type, all five types
    // ------------------------------------------------------------------

    @Test
    void qcmVariantIsPersistedLinkedAndCarriesNewContent() throws Exception {
        String sourceId = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Spring IoC core", skillId);
        when(llmPort.completeJson(anyString(), anyString(), anyString())).thenReturn("""
                {"title": "What runs the show?",
                 "statement": "Pick the IoC container.",
                 "difficulty": 3, "durationHintSec": 300, "points": 10,
                 "options": ["Spring", "Hibernate", "Kafka"],
                 "correctOptions": [0],
                 "explanation": "Spring is the container."}""");

        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + sourceId + "/variants", Map.of());

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        JsonNode body = JobTestSupport.bodyOf(result);
        // Provenance wrapper.
        assertThat(body.get("provenance").get("feature").asText()).isEqualTo("ai-question-variant");
        JsonNode variant = body.get("variant");
        // A standalone DRAFT head: its own id, same type, parent linked.
        assertThat(variant.get("id").asText()).isNotEqualTo(sourceId);
        assertThat(variant.get("type").asText()).isEqualTo("QCM");
        assertThat(variant.get("lifecycle").asText()).isEqualTo("DRAFT");
        assertThat(variant.get("variantOfQuestionId").asText()).isEqualTo(sourceId);
        // The model content landed in draft v1 (new, not copied).
        assertThat(variant.get("draft").get("title").asText()).isEqualTo("What runs the show?");
        assertThat(variant.get("draft").get("statement").asText()).isEqualTo("Pick the IoC container.");
        assertThat(variant.get("draft").get("difficulty").asInt()).isEqualTo(3);
        JsonNode qcm = variant.get("draft").get("qcm");
        assertThat(qcm.get("options")).extracting(node -> node.get("text").asText())
                .containsExactly("Spring", "Hibernate", "Kafka");
        assertThat(qcm.get("correctOptionIds").get(0).asText()).isEqualTo("o1");
        assertThat(qcm.get("explanation").asText()).isEqualTo("Spring is the container.");
        // Skills and tags travel unchanged — the model never invents them.
        assertThat(variant.get("draft").get("skills").get(0).get("name").asText())
                .startsWith("Variant ");
        // The source question is untouched (still ACTIVE, still its own content).
        JsonNode source = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "/" + sourceId));
        assertThat(source.get("lifecycle").asText()).isEqualTo("ACTIVE");
        assertThat(source.get("current").get("title").asText()).isEqualTo("Spring IoC core");

        verify(llmPort, times(1)).completeJson(anyString(), anyString(), anyString());

        // Audit: the generation row points at the variant, never the source.
        List<AuditLog> generated = auditLogRepository.findAll().stream()
                .filter(log -> "AI_VARIANT_GENERATED".equals(log.getAction())).toList();
        assertThat(generated).extracting(AuditLog::getEntityId)
                .contains(variant.get("id").asText());
        assertThat(auditLogRepository.findAll().stream()
                .filter(log -> "QUESTION_CREATED".equals(log.getAction())
                        && variant.get("id").asText().equals(log.getEntityId())))
                .isNotEmpty();
    }

    @Test
    void variantDerivesFromTheDraftWhenOneExists() throws Exception {
        String sourceId = QuestionTestSupport.createQuestion(mockMvc, session, "QCM",
                QuestionTestSupport.qcmContent("Original draft", skillId));
        when(llmPort.completeJson(anyString(), anyString(), anyString())).thenReturn("""
                {"title": "Draft remix",
                 "options": ["A-remix", "B-remix", "C-remix"],
                 "correctOptions": [2]}""");

        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + sourceId + "/variants", Map.of());

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        JsonNode variant = JobTestSupport.bodyOf(result).get("variant");
        assertThat(variant.get("variantOfQuestionId").asText()).isEqualTo(sourceId);
        assertThat(variant.get("draft").get("title").asText()).isEqualTo("Draft remix");
    }

    @Test
    void supportsQrocCodeDebugAndSystemDesign() throws Exception {
        String qroc = QuestionTestSupport.createQuestion(mockMvc, session, "QROC",
                QuestionTestSupport.qrocContent("QROC base", skillId));
        String code = QuestionTestSupport.createQuestion(mockMvc, session, "CODE",
                QuestionTestSupport.codeContent("CODE base", skillId));
        String debug = QuestionTestSupport.createQuestion(mockMvc, session, "DEBUG",
                QuestionTestSupport.debugContent("DEBUG base", skillId));
        String design = QuestionTestSupport.createQuestion(mockMvc, session, "SYSTEM_DESIGN",
                QuestionTestSupport.systemDesignContent("DESIGN base", skillId));

        when(llmPort.completeJson(anyString(), anyString(), anyString())).thenReturn("""
                {"title": "QROC remix", "statement": "What pattern inverts control?",
                 "expectedAnswer": "Inversion of control",
                 "acceptedAnswers": ["IoC"], "caseSensitive": true}""");
        assertThat(variantOf(qroc, "QROC").path("expectedAnswer").asText())
                .isEqualTo("Inversion of control");

        when(llmPort.completeJson(anyString(), anyString(), anyString())).thenReturn(
                "{\"title\": \"CODE remix\", \"starterCode\": "
                        + "\"public int sum(int[] xs)\"}");
        JsonNode codeVariant = variantOf(code, "CODE");
        assertThat(codeVariant.path("starterCode").asText()).startsWith("public int sum");
        // Language + grader material travel unchanged from the source task.
        assertThat(codeVariant.path("language").asText()).isEqualTo("JAVA");
        assertThat(codeVariant.path("testBundleRef").asText())
                .isEqualTo("question-tests/sum-java-v1.zip");

        when(llmPort.completeJson(anyString(), anyString(), anyString())).thenReturn(
                "{\"title\": \"DEBUG remix\", \"starterCode\": "
                        + "\"def mean(xs): buggy remix\"}");
        JsonNode debugVariant = variantOf(debug, "DEBUG");
        assertThat(debugVariant.path("language").asText()).isEqualTo("PYTHON");

        when(llmPort.completeJson(anyString(), anyString(), anyString())).thenReturn("""
                {"title": "DESIGN remix",
                 "requirements": ["Handle 50k concurrent sessions", "P99 < 100ms"],
                 "constraints": ["Multi-region"], "deliverable": "Diagram + text"}""");
        JsonNode designVariant = variantOf(design, "SYSTEM_DESIGN");
        assertThat(designVariant.path("requirements")).hasSize(2);
        assertThat(designVariant.path("deliverable").asText()).isEqualTo("Diagram + text");
    }

    private JsonNode variantOf(String sourceId, String type) throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + sourceId + "/variants", Map.of());
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Variant of " + sourceId + " failed: "
                    + result.getResponse().getContentAsString());
        }
        JsonNode body = JobTestSupport.bodyOf(result);
        assertThat(body.get("variant").get("type").asText()).isEqualTo(type);
        assertThat(body.get("variant").get("variantOfQuestionId").asText()).isEqualTo(sourceId);
        return switch (type) {
            case "QROC" -> body.get("variant").get("draft").get("qroc");
            case "CODE", "DEBUG" -> body.get("variant").get("draft").get("codeTasks").get(0);
            default -> body.get("variant").get("draft").get("systemDesign");
        };
    }

    // ------------------------------------------------------------------
    // Fail-closed paths
    // ------------------------------------------------------------------

    @Test
    void archivedSourcesCannotSpawnVariants() throws Exception {
        String sourceId = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Soon archived", skillId);
        JobTestSupport.postJson(mockMvc, session.token(), questionsUrl + "/" + sourceId + "/archive",
                Map.of());

        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + sourceId + "/variants", Map.of());
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void foreignQuestionsStayInvisible() throws Exception {
        TenantSession other = JobTestSupport.newTenant(mockMvc,
                "question-variant-other-" + System.nanoTime() + "@example.com", "Other Org");
        String victim = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Victim question", skillId);

        MvcResult result = JobTestSupport.postJson(mockMvc, other.token(),
                "/api/v1/orgs/" + other.orgId() + "/questions/" + victim + "/variants", Map.of());
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void invalidModelOutputFailsClosedWithoutPersisting() throws Exception {
        String sourceId = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Bad output source", skillId);
        when(llmPort.completeJson(anyString(), anyString(), anyString()))
                .thenReturn("Here is your variant: not JSON at all");
        int questionsBefore = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc,
                session.token(), questionsUrl)).get("totalItems").asInt();

        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + sourceId + "/variants", Map.of());

        assertThat(result.getResponse().getStatus()).isEqualTo(502);
        assertThat(result.getResponse().getContentAsString()).contains("AI_OUTPUT_INVALID");
        int questionsAfter = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc,
                session.token(), questionsUrl)).get("totalItems").asInt();
        assertThat(questionsAfter).isEqualTo(questionsBefore);
    }

    @Test
    void structurallyImpossibleOutputFailsClosedWithoutPersisting() throws Exception {
        String sourceId = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Weird output source", skillId);
        // Non-blank options with no correct indexes: parses fine, but the
        // answer key cannot resolve — a model failure (502), not a 422 draft.
        when(llmPort.completeJson(anyString(), anyString(), anyString())).thenReturn("""
                {"title": "Broken remix",
                 "options": ["Alpha", "Beta", "Gamma"], "correctOptions": []}""");

        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + sourceId + "/variants", Map.of());
        assertThat(result.getResponse().getStatus()).isEqualTo(502);
        assertThat(result.getResponse().getContentAsString()).contains("AI_OUTPUT_INVALID");
    }
}
