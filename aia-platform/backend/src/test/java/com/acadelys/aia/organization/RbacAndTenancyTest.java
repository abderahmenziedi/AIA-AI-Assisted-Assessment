package com.acadelys.aia.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.acadelys.aia.identity.AuthTestSupport;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.organization.domain.OrganizationMember;
import com.acadelys.aia.organization.domain.Role;
import com.acadelys.aia.organization.infrastructure.OrganizationMemberRepository;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.acadelys.aia.organization.infrastructure.RoleRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * RBAC and tenant isolation: cross-organization access is denied, membership
 * is validated from the server side, and permissions gate endpoints
 * independently of membership (prompt §14–§17).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RbacAndTenancyTest {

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

    private record Session(String accessToken, String orgPublicId) {
    }

    private Session registerAndGetOrg(String email, String name) throws Exception {
        MvcResult registered = AuthTestSupport.register(
                mockMvc, email, AuthTestSupport.VALID_PASSWORD, name);
        String token = AuthTestSupport.accessTokenOf(registered);
        MvcResult me = mockMvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token))
                .andReturn();
        String orgId = AuthTestSupport.bodyOf(me).get("organizations").get(0).get("id").asText();
        return new Session(token, orgId);
    }

    private MvcResult listMembers(String token, String orgPublicId) throws Exception {
        return mockMvc.perform(get("/api/v1/orgs/" + orgPublicId + "/members")
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    @Test
    void ownerCanListMembersOfTheirOwnOrganization() throws Exception {
        Session owner = registerAndGetOrg("tenancy-owner@example.com", "Tenancy Owner");

        MvcResult result = listMembers(owner.accessToken(), owner.orgPublicId());

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        var body = AuthTestSupport.bodyOf(result);
        assertThat(body).hasSize(1);
        assertThat(body.get(0).get("email").asText()).isEqualTo("tenancy-owner@example.com");
        assertThat(body.get(0).get("role").asText()).isEqualTo("OWNER");
    }

    @Test
    void userCannotAccessAnOrganizationTheyDoNotBelongTo() throws Exception {
        Session userA = registerAndGetOrg("tenancy-a@example.com", "Tenant A");
        Session userB = registerAndGetOrg("tenancy-b@example.com", "Tenant B");

        MvcResult crossTenant = listMembers(userA.accessToken(), userB.orgPublicId());

        assertThat(crossTenant.getResponse().getStatus()).isEqualTo(403);
        assertThat(AuthTestSupport.bodyOf(crossTenant).get("error").get("code").asText())
                .isEqualTo("ACCESS_DENIED");
    }

    @Test
    void nonexistentOrganizationLooksExactlyLikeForbidden() throws Exception {
        Session user = registerAndGetOrg("tenancy-ghost@example.com", "Ghost");

        // Valid ULID shape, no such organization: same 403 as "not a member".
        MvcResult result = listMembers(user.accessToken(), "01ARZ3NDEKTSV4RRFFQ69G5FAV");

        assertThat(result.getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void memberWithoutTheRequiredPermissionIsDenied() throws Exception {
        Session owner = registerAndGetOrg("tenancy-perm-owner@example.com", "Perm Owner");
        Session interviewer = registerAndGetOrg("tenancy-interviewer@example.com", "Interviewer");

        // Add the interviewer to the owner's organization with the
        // INTERVIEWER role, which deliberately lacks MEMBER_READ.
        var organization = organizationRepository.findByPublicId(owner.orgPublicId()).orElseThrow();
        var user = userRepository.findByEmail("tenancy-interviewer@example.com").orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(Role.INTERVIEWER).orElseThrow();
        memberRepository.save(OrganizationMember.join(organization, user.getId(), role, LocalDateTime.now()));

        MvcResult denied = listMembers(interviewer.accessToken(), owner.orgPublicId());
        assertThat(denied.getResponse().getStatus()).isEqualTo(403);

        // Owner (MEMBER_READ granted) still sees both members.
        MvcResult allowed = listMembers(owner.accessToken(), owner.orgPublicId());
        assertThat(allowed.getResponse().getStatus()).isEqualTo(200);
        assertThat(AuthTestSupport.bodyOf(allowed)).hasSize(2);
    }

    @Test
    void unauthenticatedOrganizationAccessIsRejected() throws Exception {
        Session owner = registerAndGetOrg("tenancy-anon@example.com", "Anon Org");

        MvcResult result = mockMvc.perform(get("/api/v1/orgs/" + owner.orgPublicId() + "/members"))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(401);
    }
}
