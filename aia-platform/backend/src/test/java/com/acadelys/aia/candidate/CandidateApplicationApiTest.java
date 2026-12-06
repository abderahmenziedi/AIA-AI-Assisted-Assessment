package com.acadelys.aia.candidate;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditLogRepository;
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
 * Candidate creation through the "add candidate to job" path: email
 * normalization, duplicate handling, the org candidate list/detail and the
 * recruiter status transitions.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CandidateApplicationApiTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    private TenantSession session;
    private String orgUrl;
    private String jobId;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "cand-api-" + System.nanoTime() + "@example.com", "Cand Api");
        orgUrl = "/api/v1/orgs/" + session.orgId();
        jobId = JobTestSupport.createJob(mockMvc, session, "Backend Engineer");
    }

    private String unique(String prefix) {
        return prefix + "-" + System.nanoTime() + "@example.com";
    }

    @Test
    void addingACandidateCreatesCandidateAndApplication() throws Exception {
        String email = unique("jane");
        JsonNode application = CandidateTestSupport.addCandidate(
                mockMvc, session, jobId, email, "Jane Doe");

        assertThat(application.get("status").asText()).isEqualTo("APPLIED");
        assertThat(application.get("source").asText()).isEqualTo("RECRUITER");
        assertThat(application.get("candidate").get("fullName").asText()).isEqualTo("Jane Doe");
        assertThat(application.get("candidate").get("email").asText()).isEqualTo(email);
        assertThat(application.get("job").get("title").asText()).isEqualTo("Backend Engineer");
        assertThat(application.get("invitation").isNull()).isTrue();
        // Public ULIDs only, no internal ids.
        assertThat(application.get("id").asText()).hasSize(26);
        assertThat(application.get("candidate").get("id").asText()).hasSize(26);

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.CANDIDATE_CREATED))
                .anyMatch(logEntry -> logEntry.getEntityId()
                        .equals(application.get("candidate").get("id").asText()));
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.APPLICATION_CREATED))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(application.get("id").asText()));
    }

    @Test
    void emailIsNormalizedAndExistingCandidateIsReused() throws Exception {
        String base = "john.reuse-" + System.nanoTime();
        JsonNode first = CandidateTestSupport.addCandidate(mockMvc, session, jobId,
                base + "@example.com", "John Doe");

        String secondJob = JobTestSupport.createJob(mockMvc, session, "Data Engineer");
        // Same address with different casing → same candidate.
        JsonNode second = CandidateTestSupport.addCandidate(mockMvc, session, secondJob,
                base.toUpperCase() + "@EXAMPLE.COM", "Johnny Renamed");

        assertThat(second.get("candidate").get("id").asText())
                .isEqualTo(first.get("candidate").get("id").asText());
        // Reuse never overwrites the stored identity.
        assertThat(second.get("candidate").get("fullName").asText()).isEqualTo("John Doe");
        assertThat(second.get("candidate").get("email").asText())
                .isEqualTo(base.toLowerCase() + "@example.com");
    }

    @Test
    void duplicateApplicationForTheSameJobIsRejected() throws Exception {
        String email = unique("dup");
        CandidateTestSupport.addCandidate(mockMvc, session, jobId, email, "Dup Candidate");

        MvcResult duplicate = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/applications",
                Map.of("email", email.toUpperCase(), "fullName", "Dup Candidate"));

        assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
        assertThat(JobTestSupport.bodyOf(duplicate).get("error").get("code").asText())
                .isEqualTo("APPLICATION_EXISTS");
    }

    @Test
    void invalidCandidatePayloadsAreRejected() throws Exception {
        MvcResult missingName = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/applications", Map.of("email", unique("x")));
        assertThat(missingName.getResponse().getStatus()).isEqualTo(422);

        MvcResult badEmail = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/applications",
                Map.of("email", "not-an-email", "fullName", "X"));
        assertThat(badEmail.getResponse().getStatus()).isEqualTo(422);
    }

    @Test
    void jobCandidateListSupportsSearchStatusFilterAndPagination() throws Exception {
        CandidateTestSupport.addCandidate(mockMvc, session, jobId, unique("alice"), "Alice Martin");
        CandidateTestSupport.addCandidate(mockMvc, session, jobId, unique("bob"), "Bob Stone");
        CandidateTestSupport.addCandidate(mockMvc, session, jobId, unique("carol"), "Carol Jones");

        MvcResult all = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/applications?size=2&sort=candidateName&direction=asc");
        JsonNode page = JobTestSupport.bodyOf(all);
        assertThat(page.get("totalItems").asLong()).isEqualTo(3);
        assertThat(page.get("totalPages").asInt()).isEqualTo(2);
        assertThat(page.get("items")).hasSize(2);
        assertThat(page.get("items").get(0).get("candidate").get("fullName").asText())
                .isEqualTo("Alice Martin");

        MvcResult searched = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/applications?q=bob");
        assertThat(JobTestSupport.bodyOf(searched).get("totalItems").asLong()).isEqualTo(1);

        MvcResult filtered = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/applications?status=ACCEPTED");
        assertThat(JobTestSupport.bodyOf(filtered).get("totalItems").asLong()).isZero();

        MvcResult noInvitation = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/applications?invitation=NONE");
        assertThat(JobTestSupport.bodyOf(noInvitation).get("totalItems").asLong()).isEqualTo(3);
    }

    @Test
    void candidateListAndDetailAreOrgScoped() throws Exception {
        String email = unique("detail");
        JsonNode application = CandidateTestSupport.addCandidate(
                mockMvc, session, jobId, email, "Detail Candidate");
        String candidateId = application.get("candidate").get("id").asText();

        MvcResult list = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/candidates?q=detail");
        JsonNode listBody = JobTestSupport.bodyOf(list);
        assertThat(listBody.get("totalItems").asLong()).isEqualTo(1);
        assertThat(listBody.get("items").get(0).get("applicationCount").asLong()).isEqualTo(1);

        MvcResult detail = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/candidates/" + candidateId);
        JsonNode detailBody = JobTestSupport.bodyOf(detail);
        assertThat(detail.getResponse().getStatus()).isEqualTo(200);
        assertThat(detailBody.get("fullName").asText()).isEqualTo("Detail Candidate");
        assertThat(detailBody.get("applications")).hasSize(1);
        assertThat(detailBody.get("applications").get(0).get("job").get("title").asText())
                .isEqualTo("Backend Engineer");
    }

    @Test
    void withdrawAndReopenFollowTheAllowedTransitions() throws Exception {
        JsonNode application = CandidateTestSupport.addCandidate(
                mockMvc, session, jobId, unique("wd"), "Withdraw Me");
        String applicationUrl = orgUrl + "/applications/" + application.get("id").asText();

        MvcResult withdrawn = JobTestSupport.patchJson(mockMvc, session.token(), applicationUrl,
                Map.of("status", "WITHDRAWN"));
        assertThat(withdrawn.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(withdrawn).get("status").asText()).isEqualTo("WITHDRAWN");

        MvcResult reopened = JobTestSupport.patchJson(mockMvc, session.token(), applicationUrl,
                Map.of("status", "APPLIED"));
        assertThat(reopened.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(reopened).get("status").asText()).isEqualTo("APPLIED");

        // Direct INVITED/ACCEPTED are reserved for the invitation flow.
        MvcResult forbiddenTarget = JobTestSupport.patchJson(mockMvc, session.token(), applicationUrl,
                Map.of("status", "ACCEPTED"));
        assertThat(forbiddenTarget.getResponse().getStatus()).isEqualTo(409);

        // Reopen only applies to withdrawn applications.
        MvcResult reopenActive = JobTestSupport.patchJson(mockMvc, session.token(), applicationUrl,
                Map.of("status", "APPLIED"));
        assertThat(reopenActive.getResponse().getStatus()).isEqualTo(409);

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.APPLICATION_STATUS_CHANGED))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(application.get("id").asText()));
    }

    @Test
    void applicationCountsAndStatsReturnRealNumbers() throws Exception {
        CandidateTestSupport.addCandidate(mockMvc, session, jobId, unique("c1"), "Count One");
        CandidateTestSupport.addCandidate(mockMvc, session, jobId, unique("c2"), "Count Two");

        MvcResult counts = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/applications/counts?jobIds=" + jobId);
        JsonNode countsBody = JobTestSupport.bodyOf(counts);
        assertThat(countsBody).hasSize(1);
        assertThat(countsBody.get(0).get("jobId").asText()).isEqualTo(jobId);
        assertThat(countsBody.get(0).get("count").asLong()).isEqualTo(2);

        MvcResult stats = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/candidates/stats");
        JsonNode statsBody = JobTestSupport.bodyOf(stats);
        assertThat(statsBody.get("candidates").asLong()).isEqualTo(2);
        assertThat(statsBody.get("pendingInvitations").asLong()).isZero();
        assertThat(statsBody.get("acceptedApplications").asLong()).isZero();
    }

    @Test
    void archivedJobRejectsNewCandidates() throws Exception {
        String archivedJob = JobTestSupport.createJob(mockMvc, session, "Archived Role");
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + archivedJob + "/archive", Map.of());

        MvcResult rejected = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + archivedJob + "/applications",
                Map.of("email", unique("arch"), "fullName", "Too Late"));
        assertThat(rejected.getResponse().getStatus()).isEqualTo(409);
    }
}
