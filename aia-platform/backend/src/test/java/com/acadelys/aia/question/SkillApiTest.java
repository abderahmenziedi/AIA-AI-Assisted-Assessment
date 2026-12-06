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

/** Skill taxonomy: CRUD, slug identity, archive semantics, search. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SkillApiTest {

    @Autowired
    private MockMvc mockMvc;

    private TenantSession session;
    private String skillsUrl;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "skill-api-" + System.nanoTime() + "@example.com", "Skill Api");
        skillsUrl = "/api/v1/orgs/" + session.orgId() + "/skills";
    }

    @Test
    void createsASkillWithDerivedSlug() throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(), skillsUrl, Map.of(
                "name", "Spring Boot",
                "category", "Backend",
                "description", "Spring Boot framework proficiency."));

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        JsonNode body = JobTestSupport.bodyOf(result);
        assertThat(body.get("slug").asText()).isEqualTo("spring-boot");
        assertThat(body.get("archived").asBoolean()).isFalse();
        assertThat(body.get("id").asText()).hasSize(26);
    }

    @Test
    void rejectsDuplicatesDifferingOnlyByCapitalization() throws Exception {
        JobTestSupport.postJson(mockMvc, session.token(), skillsUrl, Map.of("name", "Java"));
        MvcResult duplicate = JobTestSupport.postJson(mockMvc, session.token(), skillsUrl,
                Map.of("name", "  JAVA "));
        assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void searchesByNameCaseInsensitively() throws Exception {
        JobTestSupport.postJson(mockMvc, session.token(), skillsUrl, Map.of("name", "Angular"));
        JobTestSupport.postJson(mockMvc, session.token(), skillsUrl, Map.of("name", "SQL"));

        MvcResult result = JobTestSupport.getJson(mockMvc, session.token(), skillsUrl + "?q=angu");
        JsonNode body = JobTestSupport.bodyOf(result);
        assertThat(body).hasSize(1);
        assertThat(body.get(0).get("name").asText()).isEqualTo("Angular");
    }

    @Test
    void updatesAndRederivesTheSlug() throws Exception {
        String id = QuestionTestSupport.createSkill(mockMvc, session, "REST Api");

        MvcResult updated = JobTestSupport.patchJson(mockMvc, session.token(),
                skillsUrl + "/" + id, Map.of("name", "REST API Design", "category", "Backend"));
        assertThat(updated.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(updated).get("slug").asText()).isEqualTo("rest-api-design");
    }

    @Test
    void archiveHidesFromDefaultListAndBlocksEdits() throws Exception {
        String id = QuestionTestSupport.createSkill(mockMvc, session, "Legacy Skill");

        MvcResult archived = JobTestSupport.postJson(mockMvc, session.token(),
                skillsUrl + "/" + id + "/archive", Map.of());
        assertThat(archived.getResponse().getStatus()).isEqualTo(200);

        JsonNode defaultList = JobTestSupport.bodyOf(
                JobTestSupport.getJson(mockMvc, session.token(), skillsUrl));
        assertThat(defaultList.findValuesAsText("id")).doesNotContain(id);

        JsonNode withArchived = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc,
                session.token(), skillsUrl + "?includeArchived=true"));
        assertThat(withArchived.findValuesAsText("id")).contains(id);

        MvcResult edit = JobTestSupport.patchJson(mockMvc, session.token(),
                skillsUrl + "/" + id, Map.of("name", "Renamed"));
        assertThat(edit.getResponse().getStatus()).isEqualTo(409);

        MvcResult restored = JobTestSupport.postJson(mockMvc, session.token(),
                skillsUrl + "/" + id + "/restore", Map.of());
        assertThat(restored.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(restored).get("archived").asBoolean()).isFalse();
    }

    @Test
    void rejectsInvalidNames() throws Exception {
        MvcResult tooShort = JobTestSupport.postJson(mockMvc, session.token(), skillsUrl,
                Map.of("name", "J"));
        assertThat(tooShort.getResponse().getStatus()).isEqualTo(422);

        MvcResult symbolsOnly = JobTestSupport.postJson(mockMvc, session.token(), skillsUrl,
                Map.of("name", "!!"));
        assertThat(symbolsOnly.getResponse().getStatus()).isEqualTo(422);
    }
}
