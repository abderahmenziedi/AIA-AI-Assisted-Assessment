package com.acadelys.aia.question;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.fasterxml.jackson.databind.JsonNode;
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
 * The critical guarantees of §7/§8: published versions are immutable,
 * history stays readable, at most one published version, and editing an
 * active question flows through a new draft — never in place.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QuestionVersioningTest {

    @Autowired
    private MockMvc mockMvc;

    private TenantSession session;
    private String questionsUrl;
    private String skillId;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "question-version-" + System.nanoTime() + "@example.com", "Version Org");
        questionsUrl = "/api/v1/orgs/" + session.orgId() + "/questions";
        skillId = QuestionTestSupport.createSkill(mockMvc, session, "Ver " + System.nanoTime());
    }

    @Test
    void publishedVersionsAreImmutable() throws Exception {
        String id = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Explain dependency injection.", skillId);

        MvcResult mutate = JobTestSupport.patchJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions/1",
                Map.of("content", QuestionTestSupport.qcmContent("Rewritten!", skillId)));
        assertThat(mutate.getResponse().getStatus()).isEqualTo(409);
        assertThat(mutate.getResponse().getContentAsString()).contains("VERSION_IMMUTABLE");

        MvcResult republish = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions/1/publish", Map.of());
        assertThat(republish.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void editingAnActiveQuestionCreatesANewDraftAndPreservesHistory() throws Exception {
        String id = QuestionTestSupport.createPublishedQcm(mockMvc, session,
                "Explain dependency injection.", skillId);

        // New draft copies the published content.
        MvcResult v2 = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions", Map.of());
        assertThat(v2.getResponse().getStatus()).isEqualTo(201);
        JsonNode afterDraft = JobTestSupport.bodyOf(v2);
        assertThat(afterDraft.get("draftVersionNo").asInt()).isEqualTo(2);
        assertThat(afterDraft.get("currentVersionNo").asInt()).isEqualTo(1);
        assertThat(afterDraft.get("draft").get("title").asText())
                .isEqualTo("Explain dependency injection.");

        // Only one draft at a time.
        assertThat(JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions", Map.of()).getResponse().getStatus())
                .isEqualTo(409);

        // Edit and publish version 2.
        JobTestSupport.patchJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions/2", Map.of("content", QuestionTestSupport
                        .qcmContent("Explain dependency injection and give an example.", skillId)));
        MvcResult published = JobTestSupport.postJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions/2/publish", Map.of());
        assertThat(published.getResponse().getStatus()).isEqualTo(200);

        JsonNode detail = JobTestSupport.bodyOf(published);
        assertThat(detail.get("currentVersionNo").asInt()).isEqualTo(2);
        assertThat(detail.get("draftVersionNo").isNull()).isTrue();

        // Version 1 is superseded (ARCHIVED) but still fully readable.
        JsonNode v1 = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions/1"));
        assertThat(v1.get("status").asText()).isEqualTo("ARCHIVED");
        assertThat(v1.get("title").asText()).isEqualTo("Explain dependency injection.");
        assertThat(v1.get("qcm").get("options")).hasSize(3);

        // History endpoint lists both, newest first.
        JsonNode versions = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions"));
        assertThat(versions).hasSize(2);
        assertThat(versions.get(0).get("versionNo").asInt()).isEqualTo(2);
        assertThat(versions.get(0).get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(versions.get(1).get("status").asText()).isEqualTo("ARCHIVED");
    }

    @Test
    void draftContentCanBeEditedRepeatedly() throws Exception {
        String id = QuestionTestSupport.createQuestion(mockMvc, session, "QROC",
                QuestionTestSupport.qrocContent("First title", skillId));

        MvcResult edited = JobTestSupport.patchJson(mockMvc, session.token(),
                questionsUrl + "/" + id + "/versions/1",
                Map.of("content", QuestionTestSupport.qrocContent("Second title", skillId)));
        assertThat(edited.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JobTestSupport.bodyOf(edited);
        assertThat(body.get("title").asText()).isEqualTo("Second title");
        assertThat(body.get("status").asText()).isEqualTo("DRAFT");
        assertThat(body.get("qroc").get("expectedAnswer").asText())
                .isEqualTo("Dependency injection");
    }

    @Test
    void versionEndpointsAreOrgScoped() throws Exception {
        String id = QuestionTestSupport.createPublishedQcm(mockMvc, session, "Scoped", skillId);
        TenantSession stranger = JobTestSupport.newTenant(mockMvc,
                "question-version-stranger-" + System.nanoTime() + "@example.com", "Stranger");

        // Foreign question id inside the stranger's own org: 404.
        MvcResult result = JobTestSupport.getJson(mockMvc, stranger.token(),
                "/api/v1/orgs/" + stranger.orgId() + "/questions/" + id + "/versions/1");
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
    }
}
