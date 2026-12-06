package com.acadelys.aia.job;

import static org.assertj.core.api.Assertions.assertThat;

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
 * Job CRUD, controlled status transitions, archive semantics and the
 * paginated/filterable recruiter list.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JobApiTest {

    @Autowired
    private MockMvc mockMvc;

    private TenantSession session;
    private String jobsUrl;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "job-api-" + System.nanoTime() + "@example.com", "Job Api");
        jobsUrl = "/api/v1/orgs/" + session.orgId() + "/jobs";
    }

    @Test
    void createsAJobInDraftWithAllFields() throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(), jobsUrl, Map.of(
                "title", "Senior Backend Engineer",
                "description", "Own the scoring engine.",
                "seniorityLevel", "SENIOR",
                "location", "Paris / Remote",
                "stack", List.of("Java", "Spring Boot", "MySQL"),
                "salaryRange", Map.of("min", 60_000, "max", 75_000, "currency", "EUR", "period", "YEAR")));

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        JsonNode body = JobTestSupport.bodyOf(result);
        assertThat(body.get("status").asText()).isEqualTo("DRAFT");
        assertThat(body.get("title").asText()).isEqualTo("Senior Backend Engineer");
        assertThat(body.get("stack")).hasSize(3);
        assertThat(body.get("salaryRange").get("currency").asText()).isEqualTo("EUR");
        assertThat(body.get("pipelineState").asText()).isEqualTo("NONE");
        assertThat(body.get("archived").asBoolean()).isFalse();
        // No internal identifiers leak.
        assertThat(body.has("orgId")).isFalse();
        assertThat(body.get("id").asText()).hasSize(26);
    }

    @Test
    void rejectsInvalidCreation() throws Exception {
        MvcResult blankTitle = JobTestSupport.postJson(mockMvc, session.token(), jobsUrl,
                Map.of("title", "  "));
        assertThat(blankTitle.getResponse().getStatus()).isEqualTo(422);

        MvcResult badSalary = JobTestSupport.postJson(mockMvc, session.token(), jobsUrl, Map.of(
                "title", "Valid title",
                "salaryRange", Map.of("min", 90_000, "max", 60_000, "currency", "EUR", "period", "YEAR")));
        assertThat(badSalary.getResponse().getStatus()).isEqualTo(422);

        MvcResult badStatusValue = JobTestSupport.postJson(mockMvc, session.token(), jobsUrl, Map.of(
                "title", "Valid title", "seniorityLevel", "ROCKSTAR"));
        assertThat(badStatusValue.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void getReturnsTheJobAndUnknownIdsAre404() throws Exception {
        String jobId = JobTestSupport.createJob(mockMvc, session, "Retrieval target");

        MvcResult found = JobTestSupport.getJson(mockMvc, session.token(), jobsUrl + "/" + jobId);
        assertThat(found.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(found).get("title").asText()).isEqualTo("Retrieval target");

        MvcResult missing = JobTestSupport.getJson(mockMvc, session.token(),
                jobsUrl + "/01ARZ3NDEKTSV4RRFFQ69G5FAV");
        assertThat(missing.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void updatesEditableContent() throws Exception {
        String jobId = JobTestSupport.createJob(mockMvc, session, "Old title");

        MvcResult updated = JobTestSupport.patchJson(mockMvc, session.token(), jobsUrl + "/" + jobId,
                Map.of("title", "New title", "location", "Lyon", "stack", List.of("Kotlin")));

        assertThat(updated.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JobTestSupport.bodyOf(updated);
        assertThat(body.get("title").asText()).isEqualTo("New title");
        assertThat(body.get("location").asText()).isEqualTo("Lyon");
        assertThat(body.get("updatedAt").isNull()).isFalse();
    }

    @Test
    void enforcesTheStatusMachine() throws Exception {
        String jobId = JobTestSupport.createJob(mockMvc, session, "Status machine");
        String statusUrl = jobsUrl + "/" + jobId + "/status";

        // DRAFT → CLOSED is illegal.
        MvcResult illegal = JobTestSupport.postJson(mockMvc, session.token(), statusUrl,
                Map.of("status", "CLOSED"));
        assertThat(illegal.getResponse().getStatus()).isEqualTo(409);
        assertThat(JobTestSupport.bodyOf(illegal).get("error").get("code").asText())
                .isEqualTo("INVALID_STATUS_TRANSITION");

        // DRAFT → OPEN → PAUSED → OPEN → CLOSED → OPEN are all legal.
        for (String target : List.of("OPEN", "PAUSED", "OPEN", "CLOSED", "OPEN")) {
            MvcResult result = JobTestSupport.postJson(mockMvc, session.token(), statusUrl,
                    Map.of("status", target));
            assertThat(result.getResponse().getStatus()).as("transition to " + target).isEqualTo(200);
            assertThat(JobTestSupport.bodyOf(result).get("status").asText()).isEqualTo(target);
        }

        // Unknown status value is rejected before reaching the domain.
        MvcResult unknown = JobTestSupport.postJson(mockMvc, session.token(), statusUrl,
                Map.of("status", "BANANA"));
        assertThat(unknown.getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void archiveMakesTheJobReadOnlyAndRestoreResumesPreviousStatus() throws Exception {
        String jobId = JobTestSupport.createJob(mockMvc, session, "Archive target");
        String base = jobsUrl + "/" + jobId;

        // An OPEN job cannot be archived directly.
        JobTestSupport.postJson(mockMvc, session.token(), base + "/status", Map.of("status", "OPEN"));
        MvcResult openArchive = JobTestSupport.postJson(mockMvc, session.token(), base + "/archive", Map.of());
        assertThat(openArchive.getResponse().getStatus()).isEqualTo(409);

        // Close, then archive.
        JobTestSupport.postJson(mockMvc, session.token(), base + "/status", Map.of("status", "CLOSED"));
        MvcResult archived = JobTestSupport.postJson(mockMvc, session.token(), base + "/archive", Map.of());
        assertThat(archived.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(archived).get("archived").asBoolean()).isTrue();

        // Archived job is read-only.
        MvcResult editArchived = JobTestSupport.patchJson(mockMvc, session.token(), base,
                Map.of("title", "Should not work"));
        assertThat(editArchived.getResponse().getStatus()).isEqualTo(409);
        assertThat(JobTestSupport.bodyOf(editArchived).get("error").get("code").asText())
                .isEqualTo("JOB_ARCHIVED");

        // Restore resumes CLOSED (the pre-archive status).
        MvcResult restored = JobTestSupport.postJson(mockMvc, session.token(), base + "/restore", Map.of());
        assertThat(restored.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JobTestSupport.bodyOf(restored);
        assertThat(body.get("archived").asBoolean()).isFalse();
        assertThat(body.get("status").asText()).isEqualTo("CLOSED");
    }

    @Test
    void listPaginatesFiltersAndSearches() throws Exception {
        String alpha = JobTestSupport.createJob(mockMvc, session, "Alpha Backend");
        JobTestSupport.createJob(mockMvc, session, "Beta Frontend");
        JobTestSupport.createJob(mockMvc, session, "Gamma Backend");
        JobTestSupport.postJson(mockMvc, session.token(), jobsUrl + "/" + alpha + "/status",
                Map.of("status", "OPEN"));

        // Pagination with deterministic ordering.
        MvcResult page = JobTestSupport.getJson(mockMvc, session.token(),
                jobsUrl + "?page=0&size=2&sort=title&direction=asc");
        JsonNode pageBody = JobTestSupport.bodyOf(page);
        assertThat(pageBody.get("totalItems").asLong()).isEqualTo(3);
        assertThat(pageBody.get("totalPages").asInt()).isEqualTo(2);
        assertThat(pageBody.get("items").get(0).get("title").asText()).isEqualTo("Alpha Backend");

        // Status filter.
        MvcResult open = JobTestSupport.getJson(mockMvc, session.token(), jobsUrl + "?status=OPEN");
        assertThat(JobTestSupport.bodyOf(open).get("totalItems").asLong()).isEqualTo(1);

        // Case-insensitive title search.
        MvcResult searched = JobTestSupport.getJson(mockMvc, session.token(), jobsUrl + "?q=backend");
        assertThat(JobTestSupport.bodyOf(searched).get("totalItems").asLong()).isEqualTo(2);

        // Archived partition: nothing archived yet.
        MvcResult archivedList = JobTestSupport.getJson(mockMvc, session.token(), jobsUrl + "?archived=true");
        assertThat(JobTestSupport.bodyOf(archivedList).get("totalItems").asLong()).isZero();
    }
}
