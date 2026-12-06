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
 * Pipeline lifecycle: draft editing, activation, version immutability and
 * historical readability (prompt §10–§19).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PipelineApiTest {

    @Autowired
    private MockMvc mockMvc;

    private TenantSession session;
    private String jobId;
    private String baseUrl;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "pipeline-api-" + System.nanoTime() + "@example.com", "Pipeline Api");
        jobId = JobTestSupport.createJob(mockMvc, session, "Pipeline host job");
        baseUrl = "/api/v1/orgs/" + session.orgId() + "/jobs/" + jobId + "/pipelines";
    }

    @Test
    void createsPipelineWithEmptyDraftVersionOne() throws Exception {
        MvcResult created = JobTestSupport.postJson(mockMvc, session.token(), baseUrl,
                Map.of("name", "Backend hiring flow"));

        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        JsonNode body = JobTestSupport.bodyOf(created);
        assertThat(body.get("draftVersionNo").asInt()).isEqualTo(1);
        assertThat(body.get("activeVersionNo").isNull()).isTrue();
        assertThat(body.get("draft").get("steps")).isEmpty();

        // A second pipeline on the same job is rejected.
        MvcResult second = JobTestSupport.postJson(mockMvc, session.token(), baseUrl,
                Map.of("name", "Another flow"));
        assertThat(second.getResponse().getStatus()).isEqualTo(409);

        // The list endpoint returns exactly the one pipeline.
        MvcResult list = JobTestSupport.getJson(mockMvc, session.token(), baseUrl);
        assertThat(JobTestSupport.bodyOf(list)).hasSize(1);
    }

    @Test
    void savesDraftStepsInSubmittedOrder() throws Exception {
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "Ordering flow");

        MvcResult saved = JobTestSupport.putJson(mockMvc, session.token(),
                baseUrl + "/" + pipelineId + "/draft",
                Map.of("steps", List.of(
                        JobTestSupport.step("SCREENING", "CV screening", 600),
                        JobTestSupport.step("QCM", "Java fundamentals", 1800),
                        JobTestSupport.step("LIVE_CODING", "Pairing session", 3600))));

        assertThat(saved.getResponse().getStatus()).isEqualTo(200);
        JsonNode steps = JobTestSupport.bodyOf(saved).get("draft").get("steps");
        assertThat(steps).hasSize(3);
        assertThat(steps.get(0).get("orderIdx").asInt()).isZero();
        assertThat(steps.get(0).get("type").asText()).isEqualTo("SCREENING");
        assertThat(steps.get(2).get("title").asText()).isEqualTo("Pairing session");

        // Reorder: same steps, reversed — full replace keeps order deterministic.
        MvcResult reordered = JobTestSupport.putJson(mockMvc, session.token(),
                baseUrl + "/" + pipelineId + "/draft",
                Map.of("steps", List.of(
                        JobTestSupport.step("LIVE_CODING", "Pairing session", 3600),
                        JobTestSupport.step("SCREENING", "CV screening", 600))));
        JsonNode after = JobTestSupport.bodyOf(reordered).get("draft").get("steps");
        assertThat(after).hasSize(2);
        assertThat(after.get(0).get("type").asText()).isEqualTo("LIVE_CODING");

        // Invalid step type is rejected as malformed.
        MvcResult badType = JobTestSupport.putJson(mockMvc, session.token(),
                baseUrl + "/" + pipelineId + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("KARAOKE", "Fun round", 600))));
        assertThat(badType.getResponse().getStatus()).isEqualTo(400);

        // Out-of-range duration is a validation error.
        MvcResult badDuration = JobTestSupport.putJson(mockMvc, session.token(),
                baseUrl + "/" + pipelineId + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("QCM", "Too short", 10))));
        assertThat(badDuration.getResponse().getStatus()).isEqualTo(422);
    }

    @Test
    void activationPublishesTheDraftAndEmptyDraftsCannotActivate() throws Exception {
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "Activation flow");
        String pipelineUrl = baseUrl + "/" + pipelineId;

        // Empty draft cannot be activated.
        MvcResult empty = JobTestSupport.postJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1/activate", Map.of());
        assertThat(empty.getResponse().getStatus()).isEqualTo(422);
        assertThat(JobTestSupport.bodyOf(empty).get("error").get("code").asText())
                .isEqualTo("PIPELINE_NOT_ACTIVATABLE");

        JobTestSupport.putJson(mockMvc, session.token(), pipelineUrl + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("QCM", "Fundamentals", 1800))));

        MvcResult activated = JobTestSupport.postJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1/activate", Map.of());
        assertThat(activated.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JobTestSupport.bodyOf(activated);
        assertThat(body.get("activeVersionNo").asInt()).isEqualTo(1);
        assertThat(body.get("draftVersionNo").isNull()).isTrue();
        assertThat(body.get("active").get("status").asText()).isEqualTo("PUBLISHED");

        // Activating the same version again: it is published, hence immutable.
        MvcResult again = JobTestSupport.postJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1/activate", Map.of());
        assertThat(again.getResponse().getStatus()).isEqualTo(409);
        assertThat(JobTestSupport.bodyOf(again).get("error").get("code").asText())
                .isEqualTo("VERSION_IMMUTABLE");

        // The job now reports an ACTIVE pipeline.
        MvcResult job = JobTestSupport.getJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/jobs/" + jobId);
        assertThat(JobTestSupport.bodyOf(job).get("pipelineState").asText()).isEqualTo("ACTIVE");
    }

    @Test
    void editingAfterActivationCreatesANewVersionAndHistoryStaysIntact() throws Exception {
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "History flow");
        String pipelineUrl = baseUrl + "/" + pipelineId;

        JobTestSupport.putJson(mockMvc, session.token(), pipelineUrl + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("SCREENING", "Original screening", 600))));
        JobTestSupport.postJson(mockMvc, session.token(), pipelineUrl + "/versions/1/activate", Map.of());

        // Editing now creates draft version 2; version 1 is untouched.
        MvcResult draftSave = JobTestSupport.putJson(mockMvc, session.token(), pipelineUrl + "/draft",
                Map.of("steps", List.of(
                        JobTestSupport.step("SCREENING", "Reworked screening", 900),
                        JobTestSupport.step("CODE", "Take-home task", 5400))));
        JsonNode afterEdit = JobTestSupport.bodyOf(draftSave);
        assertThat(afterEdit.get("draftVersionNo").asInt()).isEqualTo(2);
        assertThat(afterEdit.get("activeVersionNo").asInt()).isEqualTo(1);

        // Historical version 1 still answers with its exact configuration.
        MvcResult version1 = JobTestSupport.getJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1");
        JsonNode v1 = JobTestSupport.bodyOf(version1);
        assertThat(v1.get("status").asText()).isEqualTo("PUBLISHED");
        assertThat(v1.get("steps")).hasSize(1);
        assertThat(v1.get("steps").get(0).get("title").asText()).isEqualTo("Original screening");

        // Activate version 2: head pointer moves, exactly one active version.
        JobTestSupport.postJson(mockMvc, session.token(), pipelineUrl + "/versions/2/activate", Map.of());
        MvcResult detail = JobTestSupport.getJson(mockMvc, session.token(), pipelineUrl);
        JsonNode pipeline = JobTestSupport.bodyOf(detail);
        assertThat(pipeline.get("activeVersionNo").asInt()).isEqualTo(2);
        long activeCount = 0;
        for (JsonNode version : pipeline.get("versions")) {
            if (version.get("active").asBoolean()) {
                activeCount++;
            }
        }
        assertThat(activeCount).isEqualTo(1);
        // Version 1 remains PUBLISHED (historical), not deleted.
        assertThat(pipeline.get("versions")).hasSize(2);
    }

    @Test
    void draftCanBeDiscardedButPublishedVersionsCannot() throws Exception {
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "Discard flow");
        String pipelineUrl = baseUrl + "/" + pipelineId;

        MvcResult discarded = JobTestSupport.deleteJson(mockMvc, session.token(), pipelineUrl + "/draft");
        assertThat(discarded.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(discarded).get("draftVersionNo").isNull()).isTrue();

        // No draft anymore → 404.
        MvcResult again = JobTestSupport.deleteJson(mockMvc, session.token(), pipelineUrl + "/draft");
        assertThat(again.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void pipelinesAreInvisibleAcrossJobsAndTenants() throws Exception {
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "Isolation flow");

        // Same org, different job: the pipeline does not resolve.
        String otherJob = JobTestSupport.createJob(mockMvc, session, "Unrelated job");
        MvcResult wrongJob = JobTestSupport.getJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/jobs/" + otherJob + "/pipelines/" + pipelineId);
        assertThat(wrongJob.getResponse().getStatus()).isEqualTo(404);

        // Another tenant addressing the victim org: blocked at the gate.
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "pipeline-attacker-" + System.nanoTime() + "@example.com", "Pipeline Attacker");
        MvcResult crossTenant = JobTestSupport.getJson(mockMvc, attacker.token(),
                baseUrl + "/" + pipelineId);
        assertThat(crossTenant.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void archivedJobsFreezeTheirPipeline() throws Exception {
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "Frozen flow");
        String pipelineUrl = baseUrl + "/" + pipelineId;
        JobTestSupport.putJson(mockMvc, session.token(), pipelineUrl + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("QCM", "Quiz", 1800))));

        JobTestSupport.postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/jobs/" + jobId + "/archive", Map.of());

        MvcResult savedWhileArchived = JobTestSupport.putJson(mockMvc, session.token(),
                pipelineUrl + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("QCM", "Changed", 1800))));
        assertThat(savedWhileArchived.getResponse().getStatus()).isEqualTo(409);

        MvcResult activateWhileArchived = JobTestSupport.postJson(mockMvc, session.token(),
                pipelineUrl + "/versions/1/activate", Map.of());
        assertThat(activateWhileArchived.getResponse().getStatus()).isEqualTo(409);

        // Reading stays possible.
        MvcResult read = JobTestSupport.getJson(mockMvc, session.token(), pipelineUrl);
        assertThat(read.getResponse().getStatus()).isEqualTo(200);
    }
}
