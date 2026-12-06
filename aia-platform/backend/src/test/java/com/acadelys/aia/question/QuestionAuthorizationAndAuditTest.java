package com.acadelys.aia.question;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.common.audit.AuditLog;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.acadelys.aia.organization.domain.OrganizationMember;
import com.acadelys.aia.organization.domain.Role;
import com.acadelys.aia.organization.infrastructure.OrganizationMemberRepository;
import com.acadelys.aia.organization.infrastructure.OrganizationRepository;
import com.acadelys.aia.organization.infrastructure.RoleRepository;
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
 * Authorization matrix and audit trail of the question/skill domain:
 * authentication, permission, tenant isolation, IDOR resistance (§35/§36/§38).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class QuestionAuthorizationAndAuditTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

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
                "question-auth-anon-" + System.nanoTime() + "@example.com", "Anon Org");

        assertThat(JobTestSupport.getJson(mockMvc, null,
                "/api/v1/orgs/" + owner.orgId() + "/questions").getResponse().getStatus())
                .isEqualTo(401);
        assertThat(JobTestSupport.getJson(mockMvc, null,
                "/api/v1/orgs/" + owner.orgId() + "/skills").getResponse().getStatus())
                .isEqualTo(401);
    }

    @Test
    void crossTenantAccessIsRejectedWith403() throws Exception {
        long stamp = System.nanoTime();
        TenantSession victim = JobTestSupport.newTenant(mockMvc,
                "question-auth-victim-" + stamp + "@example.com", "Victim");
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "question-auth-attacker-" + stamp + "@example.com", "Attacker");
        String skillId = QuestionTestSupport.createSkill(mockMvc, victim, "Secret skill");
        String questionId = QuestionTestSupport.createPublishedQcm(mockMvc, victim,
                "Confidential question", skillId);
        String victimUrl = "/api/v1/orgs/" + victim.orgId();

        assertThat(JobTestSupport.getJson(mockMvc, attacker.token(),
                victimUrl + "/questions").getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.getJson(mockMvc, attacker.token(),
                victimUrl + "/questions/" + questionId).getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.postJson(mockMvc, attacker.token(),
                victimUrl + "/questions/" + questionId + "/publish", Map.of())
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.postJson(mockMvc, attacker.token(),
                victimUrl + "/questions/" + questionId + "/archive", Map.of())
                .getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.getJson(mockMvc, attacker.token(),
                victimUrl + "/skills").getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.patchJson(mockMvc, attacker.token(),
                victimUrl + "/skills/" + skillId, Map.of("name", "Hijacked"))
                .getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void foreignIdsNeverResolveInYourOwnOrganization() throws Exception {
        long stamp = System.nanoTime();
        TenantSession victim = JobTestSupport.newTenant(mockMvc,
                "question-idor-victim-" + stamp + "@example.com", "Idor Victim");
        TenantSession attacker = JobTestSupport.newTenant(mockMvc,
                "question-idor-attacker-" + stamp + "@example.com", "Idor Attacker");
        String victimSkill = QuestionTestSupport.createSkill(mockMvc, victim, "Victim skill");
        String victimQuestion = QuestionTestSupport.createPublishedQcm(mockMvc, victim,
                "Victim question", victimSkill);
        String attackerUrl = "/api/v1/orgs/" + attacker.orgId();

        // Valid membership + permission, foreign ids: 404, never data.
        assertThat(JobTestSupport.getJson(mockMvc, attacker.token(),
                attackerUrl + "/questions/" + victimQuestion).getResponse().getStatus())
                .isEqualTo(404);
        assertThat(JobTestSupport.patchJson(mockMvc, attacker.token(),
                attackerUrl + "/skills/" + victimSkill, Map.of("name", "Stolen"))
                .getResponse().getStatus()).isEqualTo(404);

        // A foreign skill id used as list filter matches nothing (no leak).
        var filtered = JobTestSupport.bodyOf(JobTestSupport.getJson(mockMvc, attacker.token(),
                attackerUrl + "/questions?skillId=" + victimSkill));
        assertThat(filtered.get("items")).isEmpty();
    }

    @Test
    void recruiterRoleCanReadButNotManageQuestions() throws Exception {
        long stamp = System.nanoTime();
        TenantSession owner = JobTestSupport.newTenant(mockMvc,
                "question-perm-owner-" + stamp + "@example.com", "Perm Owner");
        String recruiterEmail = "question-perm-recruiter-" + stamp + "@example.com";
        TenantSession recruiter = JobTestSupport.newTenant(mockMvc, recruiterEmail, "Recruiter");

        // Enroll with the RECRUITER role: QUESTION_READ but no QUESTION_MANAGE.
        var organization = organizationRepository.findByPublicId(owner.orgId()).orElseThrow();
        var user = userRepository.findByEmail(recruiterEmail).orElseThrow();
        Role role = roleRepository.findByNameAndSystemTrue(Role.RECRUITER).orElseThrow();
        memberRepository.save(OrganizationMember.join(organization, user.getId(), role,
                LocalDateTime.now()));
        String orgUrl = "/api/v1/orgs/" + owner.orgId();

        assertThat(JobTestSupport.getJson(mockMvc, recruiter.token(),
                orgUrl + "/questions").getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.getJson(mockMvc, recruiter.token(),
                orgUrl + "/skills").getResponse().getStatus()).isEqualTo(200);

        MvcResult createDenied = JobTestSupport.postJson(mockMvc, recruiter.token(),
                orgUrl + "/questions", Map.of("type", "QCM",
                        "content", QuestionTestSupport.qcmContent("Denied", null)));
        assertThat(createDenied.getResponse().getStatus()).isEqualTo(403);
        assertThat(JobTestSupport.postJson(mockMvc, recruiter.token(), orgUrl + "/skills",
                Map.of("name", "Denied skill")).getResponse().getStatus()).isEqualTo(403);
    }

    @Test
    void questionAndSkillActionsLeaveAnAuditTrail() throws Exception {
        TenantSession session = JobTestSupport.newTenant(mockMvc,
                "question-audit-" + System.nanoTime() + "@example.com", "Audit Org");
        String orgUrl = "/api/v1/orgs/" + session.orgId();

        String skillId = QuestionTestSupport.createSkill(mockMvc, session, "Audited skill");
        JobTestSupport.patchJson(mockMvc, session.token(), orgUrl + "/skills/" + skillId,
                Map.of("name", "Audited skill v2"));
        String questionId = QuestionTestSupport.createQuestion(mockMvc, session, "QCM",
                QuestionTestSupport.qcmContent("Audited question", skillId));
        QuestionTestSupport.publish(mockMvc, session, questionId);
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/questions/" + questionId + "/versions", Map.of());
        JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/questions/" + questionId + "/archive", Map.of());

        List<AuditLog> logs = auditLogRepository.findAll();
        assertThat(logs.stream().filter(log -> skillId.equals(log.getEntityId()))
                .map(AuditLog::getAction))
                .contains("SKILL_CREATED", "SKILL_UPDATED");
        List<AuditLog> questionLogs = logs.stream()
                .filter(log -> questionId.equals(log.getEntityId())).toList();
        assertThat(questionLogs).extracting(AuditLog::getAction)
                .contains("QUESTION_CREATED", "QUESTION_VERSION_CREATED", "QUESTION_PUBLISHED",
                        "QUESTION_ARCHIVED");
        // Actor and organization are attached server-side on every entry.
        assertThat(questionLogs).allSatisfy(log -> {
            assertThat(log.getActorUserId()).isNotNull();
            assertThat(log.getOrgId()).isNotNull();
        });
    }
}
