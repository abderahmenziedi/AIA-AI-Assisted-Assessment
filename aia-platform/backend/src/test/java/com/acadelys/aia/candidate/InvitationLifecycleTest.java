package com.acadelys.aia.candidate;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.candidate.application.InvitationTokens;
import com.acadelys.aia.candidate.domain.Invitation;
import com.acadelys.aia.candidate.domain.InvitationStatus;
import com.acadelys.aia.candidate.infrastructure.InvitationRepository;
import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.fasterxml.jackson.databind.JsonNode;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Invitation lifecycle and token security: hashed storage, single-use
 * atomic acceptance, expiration, revocation, resend policy A and the safe
 * public resolution surface.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class InvitationLifecycleTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InvitationRepository invitationRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private TenantSession session;
    private String orgUrl;
    private String applicationId;

    @BeforeEach
    void setUp() throws Exception {
        session = JobTestSupport.newTenant(mockMvc,
                "inv-api-" + System.nanoTime() + "@example.com", "Inv Api");
        orgUrl = "/api/v1/orgs/" + session.orgId();
        String jobId = JobTestSupport.createJob(mockMvc, session, "Platform Engineer");
        JsonNode application = CandidateTestSupport.addCandidate(mockMvc, session, jobId,
                "inv-cand-" + System.nanoTime() + "@example.com", "Invited Candidate");
        applicationId = application.get("id").asText();
    }

    private void forceExpiry(String invitationPublicId) {
        jdbcTemplate.update("UPDATE invitations SET expires_at = ? WHERE public_id = ?",
                LocalDateTime.now().minusDays(1), invitationPublicId);
    }

    @Test
    void creationStoresOnlyTheHashAndReturnsTheUrlOnce() throws Exception {
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 14);
        String rawToken = CandidateTestSupport.tokenOf(invitation);

        // 32 random bytes → 43 URL-safe Base64 chars; response shape is safe.
        assertThat(rawToken).hasSize(43);
        assertThat(invitation.get("status").asText()).isEqualTo("SENT");
        assertThat(invitation.has("tokenHash")).isFalse();

        // The database knows only the SHA-256 of the token — never the raw value.
        assertThat(invitationRepository.findByTokenHash(rawToken)).isEmpty();
        assertThat(invitationRepository.findByTokenHash(
                com.acadelys.aia.candidate.application.InvitationTokens.hash(rawToken)))
                .hasValueSatisfying(stored -> {
                    assertThat(stored.getTokenHash()).doesNotContain(rawToken).hasSize(64);
                    assertThat(stored.getStatus()).isEqualTo(InvitationStatus.SENT);
                });

        // The application flips to INVITED.
        MvcResult applicationRead = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId);
        assertThat(JobTestSupport.bodyOf(applicationRead).get("status").asText()).isEqualTo("INVITED");

        // Listing invitations never returns URLs or tokens.
        MvcResult list = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId + "/invitations");
        JsonNode listBody = JobTestSupport.bodyOf(list);
        assertThat(listBody).hasSize(1);
        assertThat(listBody.get(0).get("invitationUrl").isNull()).isTrue();

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.INVITATION_CREATED))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(invitation.get("id").asText()));
    }

    @Test
    void secondActiveInvitationIsRejected() throws Exception {
        CandidateTestSupport.invite(mockMvc, session, applicationId, 7);

        MvcResult second = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId + "/invitations", Map.of());
        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        assertThat(JobTestSupport.bodyOf(second).get("error").get("code").asText())
                .isEqualTo("INVITATION_ALREADY_ACTIVE");
    }

    @Test
    void publicResolutionMarksOpenedAndStaysSafe() throws Exception {
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        String token = CandidateTestSupport.tokenOf(invitation);

        MvcResult resolved = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token);
        assertThat(resolved.getResponse().getStatus()).isEqualTo(200);
        JsonNode body = JobTestSupport.bodyOf(resolved);
        assertThat(body.get("status").asText()).isEqualTo("OPENED");
        assertThat(body.get("jobTitle").asText()).isEqualTo("Platform Engineer");
        assertThat(body.get("candidateName").asText()).isEqualTo("Invited Candidate");
        // Safe shape only — no ids, no recruiter data, no token material.
        assertThat(body.has("id")).isFalse();
        assertThat(body.has("applicationId")).isFalse();
        assertThat(body.has("tokenHash")).isFalse();

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.INVITATION_OPENED))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(invitation.get("id").asText())
                        && "ANONYMOUS".equals(logEntry.getActorType()));

        // Unknown tokens are indistinguishable 404s.
        MvcResult unknown = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/candidate/invitations/definitely-not-a-real-token-aaaaaaaaaaaaaa");
        assertThat(unknown.getResponse().getStatus()).isEqualTo(404);
    }

    @Test
    void acceptanceIsSingleUseAndFlipsTheApplication() throws Exception {
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        String token = CandidateTestSupport.tokenOf(invitation);

        MvcResult accepted = JobTestSupport.postJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token + "/accept", Map.of());
        assertThat(accepted.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(accepted).get("jobTitle").asText())
                .isEqualTo("Platform Engineer");

        MvcResult applicationRead = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId);
        JsonNode applicationBody = JobTestSupport.bodyOf(applicationRead);
        assertThat(applicationBody.get("status").asText()).isEqualTo("ACCEPTED");
        assertThat(applicationBody.get("invitation").get("status").asText()).isEqualTo("CONSUMED");

        // Single use: a second acceptance fails.
        MvcResult again = JobTestSupport.postJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token + "/accept", Map.of());
        assertThat(again.getResponse().getStatus()).isEqualTo(410);
        assertThat(JobTestSupport.bodyOf(again).get("error").get("code").asText())
                .isEqualTo("INVITATION_ALREADY_USED");

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.INVITATION_ACCEPTED))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(invitation.get("id").asText()));
    }

    @Test
    void expiredInvitationCannotBeUsed() throws Exception {
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        String token = CandidateTestSupport.tokenOf(invitation);
        forceExpiry(invitation.get("id").asText());

        MvcResult resolved = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token);
        assertThat(resolved.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(resolved).get("status").asText()).isEqualTo("EXPIRED");
        assertThat(JobTestSupport.bodyOf(resolved).get("assessment").isNull()).isTrue();

        MvcResult accepted = JobTestSupport.postJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token + "/accept", Map.of());
        assertThat(accepted.getResponse().getStatus()).isEqualTo(410);
        assertThat(JobTestSupport.bodyOf(accepted).get("error").get("code").asText())
                .isEqualTo("INVITATION_EXPIRED");

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.INVITATION_EXPIRED))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(invitation.get("id").asText()));
    }

    @Test
    void revocationKillsTheTokenImmediately() throws Exception {
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        String token = CandidateTestSupport.tokenOf(invitation);
        String invitationId = invitation.get("id").asText();

        MvcResult revoked = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/invitations/" + invitationId + "/revoke", Map.of());
        assertThat(revoked.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(revoked).get("status").asText()).isEqualTo("REVOKED");

        // Application returns to APPLIED.
        MvcResult applicationRead = JobTestSupport.getJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId);
        assertThat(JobTestSupport.bodyOf(applicationRead).get("status").asText()).isEqualTo("APPLIED");

        // The backend enforces revocation on the public surface.
        MvcResult resolved = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token);
        assertThat(JobTestSupport.bodyOf(resolved).get("status").asText()).isEqualTo("REVOKED");
        MvcResult accepted = JobTestSupport.postJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token + "/accept", Map.of());
        assertThat(accepted.getResponse().getStatus()).isEqualTo(410);
        assertThat(JobTestSupport.bodyOf(accepted).get("error").get("code").asText())
                .isEqualTo("INVITATION_REVOKED");

        // A revoked invitation cannot be revoked twice.
        MvcResult again = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/invitations/" + invitationId + "/revoke", Map.of());
        assertThat(again.getResponse().getStatus()).isEqualTo(409);

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.INVITATION_REVOKED))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(invitationId));
    }

    @Test
    void resendRevokesThePreviousInvitationAndIssuesAFreshToken() throws Exception {
        JsonNode first = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        String firstToken = CandidateTestSupport.tokenOf(first);

        MvcResult resent = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/invitations/" + first.get("id").asText() + "/resend",
                Map.of("expiresInDays", 14));
        assertThat(resent.getResponse().getStatus()).isEqualTo(201);
        JsonNode second = JobTestSupport.bodyOf(resent);
        String secondToken = CandidateTestSupport.tokenOf(second);
        assertThat(secondToken).isNotEqualTo(firstToken);

        // Old token is dead, new token works.
        MvcResult oldAccept = JobTestSupport.postJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + firstToken + "/accept", Map.of());
        assertThat(oldAccept.getResponse().getStatus()).isEqualTo(410);
        MvcResult newResolve = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + secondToken);
        assertThat(newResolve.getResponse().getStatus()).isEqualTo(200);
        assertThat(JobTestSupport.bodyOf(newResolve).get("status").asText()).isEqualTo("OPENED");

        // Resending the superseded invitation is rejected.
        MvcResult staleResend = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/invitations/" + first.get("id").asText() + "/resend", Map.of());
        assertThat(staleResend.getResponse().getStatus()).isEqualTo(409);

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.INVITATION_RESENT))
                .anyMatch(logEntry -> logEntry.getEntityId().equals(second.get("id").asText()));

        assertThat(invitationRepository.findByTokenHash(
                        com.acadelys.aia.candidate.application.InvitationTokens.hash(firstToken)))
                .hasValueSatisfying(stored ->
                        assertThat(stored.getStatus()).isEqualTo(InvitationStatus.REVOKED));
    }

    @Test
    void withdrawnApplicationCannotBeInvitedAndWithdrawRevokesActiveInvitation() throws Exception {
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        String token = CandidateTestSupport.tokenOf(invitation);

        MvcResult withdrawn = JobTestSupport.patchJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId, Map.of("status", "WITHDRAWN"));
        assertThat(withdrawn.getResponse().getStatus()).isEqualTo(200);

        // The invitation died with the withdrawal.
        MvcResult accepted = JobTestSupport.postJson(mockMvc, null,
                "/api/v1/candidate/invitations/" + token + "/accept", Map.of());
        assertThat(accepted.getResponse().getStatus()).isEqualTo(410);

        MvcResult reinvite = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId + "/invitations", Map.of());
        assertThat(reinvite.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void acceptedApplicationCannotBeReinvited() throws Exception {
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        JobTestSupport.postJson(mockMvc, null, "/api/v1/candidate/invitations/"
                + CandidateTestSupport.tokenOf(invitation) + "/accept", Map.of());

        MvcResult reinvite = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId + "/invitations", Map.of());
        assertThat(reinvite.getResponse().getStatus()).isEqualTo(409);

        MvcResult resend = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/invitations/" + invitation.get("id").asText() + "/resend", Map.of());
        assertThat(resend.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void invalidExpiryIsRejected() throws Exception {
        MvcResult tooLong = JobTestSupport.postJson(mockMvc, session.token(),
                orgUrl + "/applications/" + applicationId + "/invitations",
                Map.of("expiresInDays", 365));
        assertThat(tooLong.getResponse().getStatus()).isEqualTo(422);
    }

    @Test
    void reminderBudgetSurvivesReissuesAndCapsTheChain() throws Exception {
        LocalDateTime now = LocalDateTime.of(2026, 9, 12, 20, 0, 0);
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, session, applicationId, 7);
        Invitation current = invitationRepository.findByTokenHash(
                InvitationTokens.hash(CandidateTestSupport.tokenOf(invitation))).orElseThrow();
        current.markSent(now.minusDays(2));
        Set<InvitationStatus> remindable = Set.of(InvitationStatus.PENDING, InvitationStatus.SENT);

        // Sweep cycle #1: the fresh reissue must CARRY the reminder budget,
        // or max=2 would never bind and the chain would reissue forever.
        current.recordReminder(now.minusHours(1));
        Invitation second = Invitation.create("inv-chain-2", current.getOrgId(),
                current.getApplicationId(), InvitationTokens.hash("chain-token-2"),
                now.plusDays(14), current.getCreatedBy(), now, current.getReminderCount());
        current.revoke(now.minusHours(1).plusSeconds(1));
        second.markSent(now.minusMinutes(5));
        second = invitationRepository.save(second);
        invitationRepository.save(current);

        assertThat(second.getReminderCount()).isEqualTo(1);
        assertThat(invitationRepository.findPendingFirstReminders(remindable, now, 2, now))
                .extracting(Invitation::getPublicId).contains(second.getPublicId());

        // Sweep cycle #2: budget now 2 = max → both queries must stay silent.
        second.recordReminder(now.minusHours(1));
        Invitation third = Invitation.create("inv-chain-3", second.getOrgId(),
                second.getApplicationId(), InvitationTokens.hash("chain-token-3"),
                now.plusDays(14), second.getCreatedBy(), now, second.getReminderCount());
        second.revoke(now.minusHours(1).plusSeconds(1));
        third.markSent(now.minusMinutes(5));
        third = invitationRepository.save(third);
        invitationRepository.save(second);
        assertThat(third.getReminderCount()).isEqualTo(2);

        assertThat(invitationRepository.findPendingFirstReminders(remindable, now, 2, now))
                .extracting(Invitation::getPublicId).doesNotContain(third.getPublicId());
        assertThat(invitationRepository.findPendingRepeatReminders(remindable, now, 2, now))
                .extracting(Invitation::getPublicId).doesNotContain(third.getPublicId());
    }
}
