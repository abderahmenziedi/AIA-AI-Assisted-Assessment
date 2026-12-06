package com.acadelys.aia.candidate;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.identity.AuthTestSupport;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.organization.domain.OrganizationMember;
import com.acadelys.aia.organization.domain.Role;
import com.acadelys.aia.organization.infrastructure.OrganizationMemberRepository;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.acadelys.aia.organization.infrastructure.RoleRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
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
 * Tenant isolation and RBAC for the candidate domain: foreign organizations
 * can never resolve candidates/applications/invitations (IDOR), and the
 * CANDIDATE_READ / CANDIDATE_MANAGE permissions gate the endpoints.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class CandidateSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private OrganizationMemberRepository memberRepository;

    @Autowired
    private RoleRepository roleRepository;

    private TenantSession orgA;
    private TenantSession orgB;
    private String candidateId;
    private String applicationId;
    private String invitationId;

    @BeforeEach
    void setUp() throws Exception {
        long stamp = System.nanoTime();
        orgA = JobTestSupport.newTenant(mockMvc, "sec-a-" + stamp + "@example.com", "Sec A");
        orgB = JobTestSupport.newTenant(mockMvc, "sec-b-" + stamp + "@example.com", "Sec B");

        String jobId = JobTestSupport.createJob(mockMvc, orgA, "Isolated Role");
        JsonNode application = CandidateTestSupport.addCandidate(mockMvc, orgA, jobId,
                "sec-cand-" + stamp + "@example.com", "Isolated Candidate");
        candidateId = application.get("candidate").get("id").asText();
        applicationId = application.get("id").asText();
        invitationId = CandidateTestSupport.invite(mockMvc, orgA, applicationId, 7)
                .get("id").asText();
    }

    @Test
    void foreignOrganizationPathIsForbidden() throws Exception {
        // Org B's token addressing org A's URL space → 403 before any lookup.
        MvcResult list = JobTestSupport.getJson(mockMvc, orgB.token(),
                "/api/v1/orgs/" + orgA.orgId() + "/candidates");
        assertThat(list.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void foreignResourceIdsInsideTheOwnOrganizationAre404() throws Exception {
        // Valid resource ids, wrong tenant: indistinguishable from nonexistent.
        String base = "/api/v1/orgs/" + orgB.orgId();
        assertThat(JobTestSupport.getJson(mockMvc, orgB.token(),
                base + "/candidates/" + candidateId).getResponse().getStatus()).isEqualTo(404);
        assertThat(JobTestSupport.getJson(mockMvc, orgB.token(),
                base + "/applications/" + applicationId).getResponse().getStatus()).isEqualTo(404);
        assertThat(JobTestSupport.postJson(mockMvc, orgB.token(),
                base + "/invitations/" + invitationId + "/revoke", Map.of())
                .getResponse().getStatus()).isEqualTo(404);
        assertThat(JobTestSupport.postJson(mockMvc, orgB.token(),
                base + "/invitations/" + invitationId + "/resend", Map.of())
                .getResponse().getStatus()).isEqualTo(404);
        // Candidate identity is global, but visibility flows through
        // applications: org B sees nothing of org A's candidate.
        MvcResult listB = JobTestSupport.getJson(mockMvc, orgB.token(), base + "/candidates");
        assertThat(JobTestSupport.bodyOf(listB).get("totalItems").asLong()).isZero();
    }

    @Test
    void interviewerCanReadButNotManage() throws Exception {
        String email = "sec-interviewer-" + System.nanoTime() + "@example.com";
        AuthTestSupport.register(mockMvc, email, AuthTestSupport.VALID_PASSWORD, "Read Only");
        var organization = organizationRepository.findByPublicId(orgA.orgId()).orElseThrow();
        var user = userRepository.findByEmail(email).orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(Role.INTERVIEWER).orElseThrow();
        memberRepository.save(OrganizationMember.join(organization, user.getId(), role, LocalDateTime.now()));
        String interviewerToken = AuthTestSupport.accessTokenOf(
                AuthTestSupport.login(mockMvc, email, AuthTestSupport.VALID_PASSWORD));

        String base = "/api/v1/orgs/" + orgA.orgId();
        // CANDIDATE_READ → list and detail are allowed.
        assertThat(JobTestSupport.getJson(mockMvc, interviewerToken,
                base + "/candidates").getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.getJson(mockMvc, interviewerToken,
                base + "/applications/" + applicationId).getResponse().getStatus()).isEqualTo(200);
        // No CANDIDATE_MANAGE → mutations are denied.
        assertThat(JobTestSupport.postJson(mockMvc, interviewerToken,
                base + "/invitations/" + invitationId + "/revoke", Map.of())
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.patchJson(mockMvc, interviewerToken,
                base + "/applications/" + applicationId, Map.of("status", "WITHDRAWN"))
                .getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void unauthenticatedRecruiterEndpointsAre401() throws Exception {
        MvcResult result = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/orgs/" + orgA.orgId() + "/candidates");
        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }
}
