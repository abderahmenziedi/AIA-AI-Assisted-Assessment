package com.acadelys.aia.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.identity.AuthTestSupport;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.organization.domain.Organization;
import com.acadelys.aia.organization.domain.OrganizationMember;
import com.acadelys.aia.organization.domain.Role;
import com.acadelys.aia.organization.infrastructure.OrganizationMemberRepository;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.acadelys.aia.organization.infrastructure.RoleRepository;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Organization rename (P14): happy path with immutable slug, validation,
 * RBAC, tenant isolation and the update audit row.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OrganizationUpdateTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private OrganizationMemberRepository memberRepository;

    @Autowired
    private RoleRepository roleRepository;

    @Test
    void ownerCanRenameTheOrganizationAndTheSlugIsImmutable() throws Exception {
        TenantSession session = newTenant("rename");
        Organization before = organizationRepository.findByPublicId(session.orgId()).orElseThrow();
        String originalName = before.getName();
        String slug = before.getSlug();

        MvcResult result = JobTestSupport.patchJson(mockMvc, session.token(), orgUrl(session),
                Map.of("name", "  Renamed Organization  "));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JobTestSupport.bodyOf(result);
        assertThat(body.get("id").asText()).isEqualTo(session.orgId());
        assertThat(body.get("name").asText()).isEqualTo("Renamed Organization");
        assertThat(body.get("slug").asText()).isEqualTo(slug);

        Organization after = organizationRepository.findByPublicId(session.orgId()).orElseThrow();
        assertThat(after.getName()).isEqualTo("Renamed Organization");
        assertThat(after.getSlug()).isEqualTo(slug);

        List<AuditLog> trail = auditLogRepository
                .findByOrgIdAndEntityTypeAndEntityIdOrderByIdAsc(after.getId(), "ORGANIZATION",
                        session.orgId());
        assertThat(trail).extracting(AuditLog::getAction).contains("ORGANIZATION_UPDATED");
        AuditLog update = trail.stream()
                .filter(entry -> "ORGANIZATION_UPDATED".equals(entry.getAction()))
                .findFirst().orElseThrow();
        assertThat(update.getMetadataJson())
                .contains("\"previousName\":\"" + originalName + "\"")
                .contains("\"newName\":\"Renamed Organization\"");
        assertThat(update.getActorUserId()).isNotNull();
    }

    @Test
    void blankNameIsRejectedWith422() throws Exception {
        TenantSession session = newTenant("blank");
        String originalName = organizationRepository.findByPublicId(session.orgId())
                .orElseThrow().getName();

        MvcResult result = JobTestSupport.patchJson(mockMvc, session.token(), orgUrl(session),
                Map.of("name", "   "));

        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        assertThat(JobTestSupport.bodyOf(result).get("error").get("code").asText())
                .isEqualTo("VALIDATION_ERROR");
        assertThat(organizationRepository.findByPublicId(session.orgId()).orElseThrow().getName())
                .isEqualTo(originalName);
    }

    @Test
    void recruiterCannotRenameTheOrganization() throws Exception {
        TenantSession owner = newTenant("rbac");
        String originalName = organizationRepository.findByPublicId(owner.orgId())
                .orElseThrow().getName();
        // RECRUITER manages hiring content but deliberately lacks ORGANIZATION_MANAGE.
        TenantSession recruiter = addMember(owner, Role.RECRUITER);

        MvcResult result = JobTestSupport.patchJson(mockMvc, recruiter.token(), orgUrl(owner),
                Map.of("name", "Recruiter Rename"));

        assertThat(result.getResponse().getStatus()).isEqualTo(403);
        assertThat(organizationRepository.findByPublicId(owner.orgId()).orElseThrow().getName())
                .isEqualTo(originalName);
    }

    @Test
    void anonymousAndNonMembersAreRejected() throws Exception {
        TenantSession owner = newTenant("anon");
        TenantSession stranger = newTenant("stranger");

        MvcResult anonymous = mockMvc.perform(patch(orgUrl(owner))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Anonymous Corp\"}"))
                .andReturn();
        assertThat(anonymous.getResponse().getStatus()).isEqualTo(401);

        MvcResult crossTenant = JobTestSupport.patchJson(mockMvc, stranger.token(), orgUrl(owner),
                Map.of("name", "Hostile Rename"));
        assertThat(crossTenant.getResponse().getStatus()).isEqualTo(403);
    }

    private TenantSession newTenant(String label) throws Exception {
        return JobTestSupport.newTenant(mockMvc,
                "org-" + label + "-" + System.nanoTime() + "@example.com", "Org " + label);
    }

    /** Adds a member with the given system role to the owner's organization. */
    private TenantSession addMember(TenantSession owner, String roleName) throws Exception {
        String email = "org-member-" + System.nanoTime() + "@example.com";
        MvcResult registered = AuthTestSupport.register(mockMvc, email,
                AuthTestSupport.VALID_PASSWORD, "Org Member");
        String token = AuthTestSupport.accessTokenOf(registered);
        var organization = organizationRepository.findByPublicId(owner.orgId()).orElseThrow();
        var user = userRepository.findByEmail(email).orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(roleName).orElseThrow();
        memberRepository.save(
                OrganizationMember.join(organization, user.getId(), role, LocalDateTime.now()));
        return new TenantSession(token, owner.orgId());
    }

    private String orgUrl(TenantSession session) {
        return "/api/v1/orgs/" + session.orgId();
    }
}
