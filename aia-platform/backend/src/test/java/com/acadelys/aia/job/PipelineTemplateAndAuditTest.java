package com.acadelys.aia.job;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Template cloning independence and audit trail coverage of the job/pipeline
 * domain (prompt §20/§21).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PipelineTemplateAndAuditTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void templatesSnapshotAndClonesAreIndependent() throws Exception {
        TenantSession session = JobTestSupport.newTenant(mockMvc,
                "template-" + System.nanoTime() + "@example.com", "Template Org");
        String orgUrl = "/api/v1/orgs/" + session.orgId();

        // Source pipeline with two steps.
        String sourceJob = JobTestSupport.createJob(mockMvc, session, "Template source job");
        String sourcePipeline = JobTestSupport.createPipeline(mockMvc, session, sourceJob, "Source flow");
        String sourceUrl = orgUrl + "/jobs/" + sourceJob + "/pipelines/" + sourcePipeline;
        JobTestSupport.putJson(mockMvc, session.token(), sourceUrl + "/draft",
                Map.of("steps", List.of(
                        JobTestSupport.step("SCREENING", "Screening call", 900),
                        JobTestSupport.step("CODE", "Take-home", 5400))));

        // Save as template.
        MvcResult templateCreated = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/pipeline-templates",
                Map.of("name", "Standard backend flow", "pipelineId", sourcePipeline));
        assertThat(templateCreated.getResponse().getStatus()).isEqualTo(201);
        JsonNode template = JobTestSupport.bodyOf(templateCreated);
        assertThat(template.get("stepCount").asInt()).isEqualTo(2);
        String templateId = template.get("id").asText();

        MvcResult templates = JobTestSupport.getJson(mockMvc, session.token(), orgUrl + "/pipeline-templates");
        assertThat(JobTestSupport.bodyOf(templates)).hasSize(1);

        // New job + pipeline seeded from the template.
        String targetJob = JobTestSupport.createJob(mockMvc, session, "Template target job");
        MvcResult cloned = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + targetJob + "/pipelines",
                Map.of("name", "Cloned flow", "templateId", templateId));
        assertThat(cloned.getResponse().getStatus()).isEqualTo(201);
        JsonNode clonedBody = JobTestSupport.bodyOf(cloned);
        String clonedPipeline = clonedBody.get("id").asText();
        assertThat(clonedBody.get("draft").get("steps")).hasSize(2);
        assertThat(clonedBody.get("draft").get("steps").get(0).get("title").asText())
                .isEqualTo("Screening call");

        // Mutating the clone must not touch the source pipeline's draft.
        JobTestSupport.putJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + targetJob + "/pipelines/" + clonedPipeline + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("CULTURE_FIT", "Values chat", 1800))));

        MvcResult source = JobTestSupport.getJson(mockMvc, session.token(), sourceUrl);
        JsonNode sourceSteps = JobTestSupport.bodyOf(source).get("draft").get("steps");
        assertThat(sourceSteps).hasSize(2);
        assertThat(sourceSteps.get(0).get("title").asText()).isEqualTo("Screening call");
    }

    @Test
    void templateFromUnknownPipelineIs404() throws Exception {
        TenantSession session = JobTestSupport.newTenant(mockMvc,
                "template-404-" + System.nanoTime() + "@example.com", "Template 404");
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/pipeline-templates",
                Map.of("name", "Ghost", "pipelineId", "01ARZ3NDEKTSV4RRFFQ69G5FAV"));
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void domainActionsLeaveAnAuditTrailWithServerSideActor() throws Exception {
        TenantSession session = JobTestSupport.newTenant(mockMvc,
                "audit-trail-" + System.nanoTime() + "@example.com", "Audit Org");
        String orgUrl = "/api/v1/orgs/" + session.orgId();

        String jobId = JobTestSupport.createJob(mockMvc, session, "Audited job");
        JobTestSupport.postJson(mockMvc, session.token(), orgUrl + "/jobs/" + jobId + "/status",
                Map.of("status", "OPEN"));
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId, "Audited flow");
        JobTestSupport.putJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/pipelines/" + pipelineId + "/draft",
                Map.of("steps", List.of(JobTestSupport.step("QCM", "Quiz", 1800))));
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/pipelines/" + pipelineId + "/versions/1/activate", Map.of());

        List<AuditLog> logs = auditLogRepository.findAll();
        List<String> jobActions = logs.stream()
                .filter(logEntry -> jobId.equals(logEntry.getEntityId()))
                .map(AuditLog::getAction)
                .toList();
        assertThat(jobActions).contains("JOB_CREATED", "JOB_STATUS_CHANGED");

        List<AuditLog> pipelineLogs = logs.stream()
                .filter(logEntry -> pipelineId.equals(logEntry.getEntityId()))
                .toList();
        assertThat(pipelineLogs).extracting(AuditLog::getAction)
                .contains("PIPELINE_CREATED", "PIPELINE_VERSION_CREATED",
                        "PIPELINE_DRAFT_SAVED", "PIPELINE_ACTIVATED");
        // Actor is attached server-side on every entry.
        assertThat(pipelineLogs).allSatisfy(logEntry -> {
            assertThat(logEntry.getActorUserId()).isNotNull();
            assertThat(logEntry.getOrgId()).isNotNull();
            assertThat(logEntry.getEntityType()).isEqualTo("PIPELINE");
        });
    }
}
