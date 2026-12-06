package com.acadelys.aia.common.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.acadelys.aia.candidate.CandidateTestSupport;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.identity.domain.User;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.liveinterview.application.LiveEditorService;
import com.acadelys.aia.liveinterview.application.LiveEditorService.EditorSnapshot;
import com.acadelys.aia.organization.domain.Organization;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Collaborative editor (B1) end-to-end verification: shared document
 * snapshot, op application with clamping and op-sequence stamping, REST
 * visibility of applied edits, and rejection of edits on inactive
 * interviews.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LiveEditorServiceTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private LiveEditorService editorService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
        TenantContextHolder.clear();
    }

    @Test
    void refusesLiveRoomForApplicationThatIsNotAccepted() throws Exception {
        String email = "not-accepted-" + System.nanoTime() + "@example.com";
        TenantSession tenant = JobTestSupport.newTenant(mockMvc, email, "Guard Owner");
        String orgUrl = "/api/v1/orgs/" + tenant.orgId();
        String jobId = JobTestSupport.createJob(mockMvc, tenant, "Guard job");
        JsonNode application = CandidateTestSupport.addCandidate(
                mockMvc, tenant, jobId, "guard-" + System.nanoTime() + "@example.com", "Guard Candidate");

        MvcResult created = JobTestSupport.postJson(mockMvc, tenant.token(), orgUrl + "/live-interviews",
                Map.of("applicationId", application.get("id").asText(), "durationMinutes", 60));

        assertThat(created.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void appliesOpsSeriallyWithClampingAndSequenceGrowth() throws Exception {
        String email = "editor-" + System.nanoTime() + "@example.com";
        TenantSession tenant = JobTestSupport.newTenant(mockMvc, email, "Editor Owner");
        String orgUrl = "/api/v1/orgs/" + tenant.orgId();

        String jobId = JobTestSupport.createJob(mockMvc, tenant, "Editor job");
        JsonNode application = CandidateTestSupport.addCandidate(
                mockMvc, tenant, jobId, "candidate-" + System.nanoTime() + "@example.com", "Editor Candidate");
        String applicationId = application.get("id").asText();

        // A live room is only allowed for an accepted application: invite and accept first.
        String token = CandidateTestSupport.tokenOf(CandidateTestSupport.invite(mockMvc, tenant, applicationId, null));
        JobTestSupport.postJson(mockMvc, null, "/api/v1/candidate/invitations/" + token + "/accept", Map.of());

        // Create + open the lobby so edits are permitted.
        MvcResult created = JobTestSupport.postJson(mockMvc, tenant.token(), orgUrl + "/live-interviews",
                Map.of("applicationId", applicationId, "durationMinutes", 60));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        String interviewId = JobTestSupport.bodyOf(created).get("id").asText();
        MvcResult lobby = JobTestSupport.postJson(mockMvc, tenant.token(),
                orgUrl + "/live-interviews/" + interviewId + "/open-lobby", Map.of());
        assertThat(lobby.getResponse().getStatus()).isEqualTo(200);

        // Manually install the trusted context (this test bypasses the HTTP filters).
        User user = userRepository.findByEmail(email).orElseThrow();
        Organization organization = organizationRepository.findByPublicId(tenant.orgId()).orElseThrow();
        AuthenticatedUser authenticatedUser = installContext(user, organization);

        // Initial snapshot is empty.
        EditorSnapshot initial = editorService.snapshot(interviewId);
        assertThat(initial.opSequence()).isZero();
        assertThat(initial.content()).isEmpty();

        // First op: insert a line.
        LiveEditorService.AppliedOp first =
                editorService.applyOp(interviewId, "client-op-1", 0, 0, "const value = 42;",
                        authenticatedUser, null);
        assertThat(first.opSequence()).isEqualTo(1);
        assertThat(first.fromParticipantId()).isNull();
        assertThat(first.editorDisplayName()).isEqualTo("Editor Owner");

        // Second op: out-of-range range is clamped to the document end.
        LiveEditorService.AppliedOp second =
                editorService.applyOp(interviewId, "client-op-2", 999, 999, "x",
                        authenticatedUser, 12L);
        assertThat(second.opSequence()).isEqualTo(2);
        assertThat(second.from()).isEqualTo("const value = 42;".length());
        assertThat(second.to()).isEqualTo("const value = 42;".length());

        // Snapshot reflects both ops; sequence has grown.
        EditorSnapshot snapshot = editorService.snapshot(interviewId);
        assertThat(snapshot.opSequence()).isEqualTo(2);
        assertThat(snapshot.content()).isEqualTo("const value = 42;x");

        // Applied edits are visible over REST with the real tenant context.
        MvcResult rest = mockMvc.perform(get(orgUrl + "/live-interviews/" + interviewId + "/editor")
                        .header("Authorization", "Bearer " + tenant.token()))
                .andReturn();
        assertThat(rest.getResponse().getStatus()).isEqualTo(200);
        ObjectMapper json = new ObjectMapper();
        JsonNode body = json.readTree(rest.getResponse().getContentAsString());
        assertThat(body.get("opSequence").asLong()).isEqualTo(2);
        assertThat(body.get("content").asText()).isEqualTo("const value = 42;x");

        // Edits are rejected once the interview is no longer active.
        MvcResult done = JobTestSupport.postJson(mockMvc, tenant.token(),
                orgUrl + "/live-interviews/" + interviewId + "/cancel", Map.of());
        assertThat(done.getResponse().getStatus()).isEqualTo(200);
        // MockMvc calls clear the thread-local context; re-install it.
        installContext(user, organization);
        assertThatThrownBy(() -> editorService.applyOp(interviewId, "client-op-3", 0, 0, "y",
                authenticatedUser, null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("inactive");
    }

    private AuthenticatedUser installContext(User user, Organization organization) {
        AuthenticatedUser authenticatedUser =
                new AuthenticatedUser(user.getId(), user.getPublicId(), user.getEmail(),
                        user.getFullName(), false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(authenticatedUser, null, List.of()));
        TenantContextHolder.set(new OrgContext(organization.getId(), organization.getPublicId(),
                organization.getName(), "OWNER", Set.of()));
        return authenticatedUser;
    }

    @Test
    void rejectsPersistenceAndValidationErrors() throws Exception {
        // No identity context at all -> snapshot cannot resolve the org.
        assertThatThrownBy(() -> editorService.snapshot("does-not-exist"))
                .isInstanceOf(AccessDeniedException.class);
    }
}