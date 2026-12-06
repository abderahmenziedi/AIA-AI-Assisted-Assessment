package com.acadelys.aia.question;

import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Helpers for driving the skill/question API in tests. */
public final class QuestionTestSupport {

    private QuestionTestSupport() {
    }

    /** Creates a skill and returns its public id. */
    public static String createSkill(MockMvc mockMvc, TenantSession session, String name)
            throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/skills", Map.of("name", name));
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Skill creation failed: "
                    + result.getResponse().getContentAsString());
        }
        return JobTestSupport.bodyOf(result).get("id").asText();
    }

    /** Publishable QCM content mapped 100% to one skill. */
    public static Map<String, Object> qcmContent(String title, String skillId) {
        Map<String, Object> content = baseContent(title, skillId);
        content.put("qcm", Map.of(
                "mode", "SINGLE",
                "options", List.of(Map.of("text", "A bean container"),
                        Map.of("text", "A database"), Map.of("text", "A message broker")),
                "correctOptions", List.of(0),
                "explanation", "Spring's core is the IoC container."));
        return content;
    }

    /** Publishable QROC content. */
    public static Map<String, Object> qrocContent(String title, String skillId) {
        Map<String, Object> content = baseContent(title, skillId);
        content.put("qroc", Map.of(
                "expectedAnswer", "Dependency injection",
                "acceptedAnswers", List.of("DI", "inversion of control"),
                "caseSensitive", false));
        return content;
    }

    /** Publishable CODE content with one Java task. */
    public static Map<String, Object> codeContent(String title, String skillId) {
        Map<String, Object> content = baseContent(title, skillId);
        content.put("codeTasks", List.of(Map.of(
                "language", "JAVA",
                "starterCode", "public int sum(int[] xs) { return 0; }",
                "testBundleRef", "question-tests/sum-java-v1.zip",
                "timeLimitSec", 10,
                "memoryLimitMb", 256,
                "hiddenTests", true)));
        return content;
    }

    /** Publishable DEBUG content (buggy starter code required). */
    public static Map<String, Object> debugContent(String title, String skillId) {
        Map<String, Object> content = baseContent(title, skillId);
        content.put("codeTasks", List.of(Map.of(
                "language", "PYTHON",
                "starterCode", "def mean(xs):\n    return sum(xs) / (len(xs) - 1)",
                "testBundleRef", "question-tests/mean-python-v1.zip",
                "timeLimitSec", 5,
                "memoryLimitMb", 128)));
        return content;
    }

    /** Publishable SYSTEM_DESIGN content. */
    public static Map<String, Object> systemDesignContent(String title, String skillId) {
        Map<String, Object> content = baseContent(title, skillId);
        content.put("systemDesign", Map.of(
                "requirements", List.of("Handle 10k concurrent sessions", "P99 < 200ms"),
                "constraints", List.of("EU data residency"),
                "deliverable", "Architecture diagram with a short written rationale",
                "submissionTypes", List.of("DIAGRAM", "DOCUMENT")));
        return content;
    }

    private static Map<String, Object> baseContent(String title, String skillId) {
        Map<String, Object> content = new HashMap<>();
        content.put("title", title);
        content.put("statement", "Full statement of " + title);
        content.put("difficulty", 2);
        content.put("durationHintSec", 600);
        content.put("points", 10);
        if (skillId != null) {
            content.put("skills", List.of(Map.of("skillId", skillId, "weight", 1)));
        }
        return content;
    }

    /** Creates a question and returns its public id. */
    public static String createQuestion(MockMvc mockMvc, TenantSession session, String type,
            Map<String, Object> content) throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/questions",
                Map.of("type", type, "content", content));
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Question creation failed: "
                    + result.getResponse().getContentAsString());
        }
        return JobTestSupport.bodyOf(result).get("id").asText();
    }

    /** Publishes the question's current draft. */
    public static void publish(MockMvc mockMvc, TenantSession session, String questionId)
            throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/questions/" + questionId + "/publish",
                Map.of());
        if (result.getResponse().getStatus() != 200) {
            throw new AssertionError("Publish failed: "
                    + result.getResponse().getContentAsString());
        }
    }

    /** Creates a published QCM question in one call and returns its id. */
    public static String createPublishedQcm(MockMvc mockMvc, TenantSession session, String title,
            String skillId) throws Exception {
        String id = createQuestion(mockMvc, session, "QCM", qcmContent(title, skillId));
        publish(mockMvc, session, id);
        return id;
    }
}
