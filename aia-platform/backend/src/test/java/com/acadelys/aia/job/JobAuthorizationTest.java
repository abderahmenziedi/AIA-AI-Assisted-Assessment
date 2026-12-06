package com.acadelys.aia.job;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.organization.domain.OrganizationMember;
import com.acadelys.aia.organization.domain.Role;
import com.acadelys.aia.organization.infrastructure.OrganizationMemberRepository;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.acadelys.aia.organization.infrastructure.RoleRepository;
import java.time.LocalDateTime;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Authorization matrix for the job domain: authentication, permission,
 * tenant membership and IDOR resistance (prompt §5/§29).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class JobAuthorizationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Autowired
    private OrganizationMemberRepository memberRepository;

    @Test
    void unauthenticatedRequestsAreRejectedWith401() throws Exception {
        TenantSession owner = JobTestSupport.newTenant(mockMvc,
                "job-auth-anon-" + System.nanoTime() + "@example.com", "Anon Org");

        MvcResult result = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/orgs/" + owner.orgId() + "/jobs");
        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void crossTenantAccessIsRejectedWith403() throws Exception {
        long stamp = System.nanoTime();
        TenantSession victim = JobTestSupport.newTenant(mockMvc,
                "job-auth-victim-" + stamp + "@example.com", "Victim");
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "job-auth-attacker-" + stamp + "@example.com", "Attacker");
        String jobId = JobTestSupport.createJob(mockMvc, victim, "Confidential role");

        // Attacker addresses the victim's organization directly.
        MvcResult list = JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + victim.orgId() + "/jobs");
        assertThat(list.getResponse().getStatus()).isEqualTo(403);

        MvcResult read = JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + victim.orgId() + "/jobs/" + jobId);
        assertThat(read.getResponse().getStatus()).isEqualTo(403);

        MvcResult mutate = JobTestSupport.postJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + victim.orgId() + "/jobs/" + jobId + "/archive", Map.of());
        assertThat(mutate.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void jobIdsFromAnotherOrganizationDoNotResolveInYourOwn() throws Exception {
        long stamp = System.nanoTime();
        TenantSession victim = JobTestSupport.newTenant(mockMvc,
                "job-idor-victim-" + stamp + "@example.com", "Idor Victim");
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "job-idor-attacker-" + stamp + "@example.com", "Idor Attacker");
        String victimJob = JobTestSupport.createJob(mockMvc, victim, "Victim job");

        // Valid membership + valid permission, but a foreign job id: 404,
        // never the other tenant's data.
        MvcResult result = JobTestSupport.getJson(mockMvc, attacker.token(),
                "/api/v1/orgs/" + attacker.orgId() + "/jobs/" + victimJob);
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void memberWithoutJobCreatePermissionIsDenied() throws Exception {
        long stamp = System.nanoTime();
        TenantSession owner = JobTestSupport.newTenant(mockMvc,
                "job-perm-owner-" + stamp + "@example.com", "Perm Owner");
        String interviewerEmail = "job-perm-interviewer-" + stamp + "@example.com";
        TenantSession interviewer = JobTestSupport.newTenant(mockMvc, interviewerEmail, "Interviewer");

        // Enroll the interviewer in the owner's org with the INTERVIEWER
        // role: JOB_READ + PIPELINE_READ, but no JOB_CREATE/PIPELINE_MANAGE.
        var organization = organizationRepository.findByPublicId(owner.orgId()).orElseThrow();
        var user = userRepository.findByEmail(interviewerEmail).orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(Role.INTERVIEWER).orElseThrow();
        memberRepository.save(OrganizationMember.join(organization, user.getId(), role, LocalDateTime.now()));

        MvcResult denied = JobTestSupport.postJson(mockMvc, interviewer.token(),
                "/api/v1/orgs/" + owner.orgId() + "/jobs", Map.of("title", "Not allowed"));
        assertThat(denied.getResponse().getStatus()).isEqualTo(403);

        MvcResult allowed = JobTestSupport.getJson(mockMvc, interviewer.token(),
                "/api/v1/orgs/" + owner.orgId() + "/jobs");
        assertThat(allowed.getResponse().getStatus()).isEqualTo(200);

        String jobId = JobTestSupport.createJob(mockMvc, owner, "Pipeline perm target");
        MvcResult pipelineDenied = JobTestSupport.postJson(mockMvc, interviewer.token(),
                "/api/v1/orgs/" + owner.orgId() + "/jobs/" + jobId + "/pipelines",
                Map.of("name", "Not allowed"));
        assertThat(pipelineDenied.getResponse().getStatus()).isEqualTo(403);
    }
}
