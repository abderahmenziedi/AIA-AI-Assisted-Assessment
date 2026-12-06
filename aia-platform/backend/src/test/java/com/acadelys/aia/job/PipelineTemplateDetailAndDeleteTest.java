package com.acadelys.aia.job;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.identity.AuthTestSupport;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Template detail and deletion (P14): parsed step definitions, tenant
 * isolation, RBAC and the deletion audit row.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PipelineTemplateDetailAndDeleteTest {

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
    void detailReturnsTheParsedStepDefinition() throws Exception {
        TenantSession session = newTenant("detail");
        String templateId = newTemplate(session, "Detail flow");

        MvcResult result = JobTestSupport.getJson(mockMvc, session.token(),
                templateUrl(session, templateId));

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JobTestSupport.bodyOf(result);
        assertThat(body.get("id").asText()).isEqualTo(templateId);
        assertThat(body.get("name").asText()).isEqualTo("Detail flow");
        assertThat(body.get("description").asText()).isEqualTo("Reusable flow");
        assertThat(body.get("stepCount").asInt()).isEqualTo(2);
        assertThat(body.get("createdAt").isTextual()).isTrue();
        JsonNode steps = body.get("steps");
        assertThat(steps).hasSize(2);
        assertThat(steps.get(0).get("type").asText()).isEqualTo("SCREENING");
        assertThat(steps.get(0).get("title").asText()).isEqualTo("Screening call");
        assertThat(steps.get(0).get("durationSec").asInt()).isEqualTo(900);
        assertThat(steps.get(1).get("type").asText()).isEqualTo("CODE");
        assertThat(steps.get(1).get("title").asText()).isEqualTo("Take-home");
        assertThat(steps.get(1).get("durationSec").asInt()).isEqualTo(5400);
    }

    @Test
    void detailAndDeleteAreTenantScoped() throws Exception {
        TenantSession owner = newTenant("owner");
        TenantSession stranger = newTenant("stranger");
        String templateId = newTemplate(owner, "Scoped flow");

        // A foreign template id inside the stranger's own org is a plain 404.
        assertThat(JobTestSupport.getJson(mockMvc, stranger.token(),
                templateUrl(stranger, templateId)).getResponse().getStatus()).isEqualTo(404);
        assertThat(JobTestSupport.deleteJson(mockMvc, stranger.token(),
                templateUrl(stranger, templateId)).getResponse().getStatus()).isEqualTo(404);
        // The owner's org path itself is not visible to the stranger.
        assertThat(JobTestSupport.getJson(mockMvc, stranger.token(),
                templateUrl(owner, templateId)).getResponse().getStatus()).isEqualTo(403);
        // Anonymous callers are rejected.
        assertThat(JobTestSupport.getJson(mockMvc, null, templateUrl(owner, templateId))
                .getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void deleteRequiresPipelineManage() throws Exception {
        TenantSession owner = newTenant("del-perm");
        String templateId = newTemplate(owner, "Guarded flow");
        TenantSession interviewer = addMember(owner, Role.INTERVIEWER);

        // INTERVIEWER holds PIPELINE_READ but not PIPELINE_MANAGE.
        assertThat(JobTestSupport.getJson(mockMvc, interviewer.token(),
                templateUrl(owner, templateId)).getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.deleteJson(mockMvc, interviewer.token(),
                templateUrl(owner, templateId)).getResponse().getStatus()).isEqualTo(403);

        // The template survives the rejected deletion.
        assertThat(JobTestSupport.getJson(mockMvc, owner.token(),
                templateUrl(owner, templateId)).getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void deleteRemovesTheTemplateAndWritesAnAuditRow() throws Exception {
        TenantSession session = newTenant("delete");
        String templateId = newTemplate(session, "Disposable flow");

        assertThat(JobTestSupport.deleteJson(mockMvc, session.token(),
                templateUrl(session, templateId)).getResponse().getStatus()).isEqualTo(204);
        assertThat(JobTestSupport.getJson(mockMvc, session.token(),
                templateUrl(session, templateId)).getResponse().getStatus()).isEqualTo(404);
        assertThat(JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/pipeline-templates"))).isEmpty();

        List<AuditLog> trail = auditLogRepository.findAll().stream()
                .filter(entry -> templateId.equals(entry.getEntityId()))
                .toList();
        assertThat(trail).extracting(AuditLog::getAction)
                .contains("PIPELINE_TEMPLATE_CREATED", "PIPELINE_TEMPLATE_DELETED");
        AuditLog deletion = trail.stream()
                .filter(entry -> "PIPELINE_TEMPLATE_DELETED".equals(entry.getAction()))
                .findFirst().orElseThrow();
        assertThat(deletion.getEntityType()).isEqualTo("PIPELINE_TEMPLATE");
        assertThat(deletion.getMetadataJson())
                .contains("\"name\":\"Disposable flow\"")
                .contains("\"stepCount\":2");
        assertThat(deletion.getActorUserId()).isNotNull();
        assertThat(deletion.getOrgId()).isNotNull();
    }

    private TenantSession newTenant(String label) throws Exception {
        return JobTestSupport.newTenant(mockMvc,
                "tpl-" + label + "-" + System.nanoTime() + "@example.com", "Tpl " + label);
    }

    /** Adds a member with the given system role to the owner's organization. */
    private TenantSession addMember(TenantSession owner, String roleName) throws Exception {
        String email = "tpl-member-" + System.nanoTime() + "@example.com";
        MvcResult registered = AuthTestSupport.register(mockMvc, email,
                AuthTestSupport.VALID_PASSWORD, "Template Member");
        String token = AuthTestSupport.accessTokenOf(registered);
        var organization = organizationRepository.findByPublicId(owner.orgId()).orElseThrow();
        var user = userRepository.findByEmail(email).orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(roleName).orElseThrow();
        memberRepository.save(
                OrganizationMember.join(organization, user.getId(), role, LocalDateTime.now()));
        return new TenantSession(token, owner.orgId());
    }

    /** Creates a two-step template of the given name; returns its public id. */
    private String newTemplate(TenantSession session, String name) throws Exception {
        String orgUrl = "/api/v1/orgs/" + session.orgId();
        String jobId = JobTestSupport.createJob(mockMvc, session, name + " job");
        String pipelineId = JobTestSupport.createPipeline(mockMvc, session, jobId,
                name + " pipeline");
        MvcResult draft = JobTestSupport.putJson(mockMvc, session.token(),
                orgUrl + "/jobs/" + jobId + "/pipelines/" + pipelineId + "/draft",
                Map.of("steps", List.of(
                        JobTestSupport.step("SCREENING", "Screening call", 900),
                        JobTestSupport.step("CODE", "Take-home", 5400))));
        assertThat(draft.getResponse().getStatus()).isEqualTo(200);
        MvcResult created = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/pipeline-templates",
                Map.of("name", name, "description", "Reusable flow", "pipelineId", pipelineId));
        assertThat(created.getResponse().getStatus()).isEqualTo(201);
        return JobTestSupport.bodyOf(created).get("id").asText();
    }

    private String templateUrl(TenantSession session, String templateId) {
        return "/api/v1/orgs/" + session.orgId() + "/pipeline-templates/" + templateId;
    }
}
