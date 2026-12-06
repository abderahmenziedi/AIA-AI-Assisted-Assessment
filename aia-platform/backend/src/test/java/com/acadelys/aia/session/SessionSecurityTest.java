package com.acadelys.aia.session;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.candidate.CandidateTestSupport;
import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.session.SessionTestSupport.Scenario;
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
 * Session security guards (§17–§19, §40, §42, §53): token possession is
 * the only credential, unknown tokens reveal nothing, progression cannot
 * be bypassed, tenants stay isolated and client timestamps never drive
 * the authoritative timers.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SessionSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void unknownTokensFailWithoutExistenceHints() throws Exception {
        MvcResult result = SessionTestSupport.state(mockMvc,
                "guessed-token-that-does-not-exist-1234567890");
        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        assertThat(result.getResponse().getContentAsString()).doesNotContain("invitation");
    }

    @Test
    void unacceptedInvitationsCannotReachTheRuntime() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        // The invitation exists but was never accepted.
        MvcResult result = SessionTestSupport.state(mockMvc, scenario.invitationToken());
        assertThat(result.getResponse().getStatus()).isEqualTo(409);
        assertThat(result.getResponse().getContentAsString()).contains("SESSION_NOT_READY");

        MvcResult startAttempt = SessionTestSupport.start(mockMvc, scenario.invitationToken());
        assertThat(startAttempt.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void strictSequentialProgressionCannotBeBypassed() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());

        // Mutations before start: the session is READY, nothing is open.
        MvcResult earlySave = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                1, scenario.qcmQuestion1(), Map.of("selectedOptionIds", List.of()));
        assertThat(earlySave.getResponse().getStatus()).isEqualTo(409);
        assertThat(earlySave.getResponse().getContentAsString()).contains("SESSION_NOT_STARTED");

        SessionTestSupport.start(mockMvc, scenario.invitationToken());

        // The future step stays locked for start, save and submit alike.
        MvcResult lockedStart = SessionTestSupport.startStep(mockMvc,
                scenario.invitationToken(), 2);
        assertThat(lockedStart.getResponse().getStatus()).isEqualTo(409);
        assertThat(lockedStart.getResponse().getContentAsString()).contains("STEP_LOCKED");
        MvcResult lockedSave = SessionTestSupport.saveAnswer(mockMvc, scenario.invitationToken(),
                2, scenario.qrocQuestion(), Map.of("text", "sneak"));
        assertThat(lockedSave.getResponse().getStatus()).isEqualTo(409);
        MvcResult lockedSubmit = SessionTestSupport.submitStep(mockMvc,
                scenario.invitationToken(), 2);
        assertThat(lockedSubmit.getResponse().getStatus()).isEqualTo(409);

        // The unlocked step still requires an explicit start before writes.
        MvcResult availableSave = SessionTestSupport.saveAnswer(mockMvc,
                scenario.invitationToken(), 1, scenario.qcmQuestion1(),
                Map.of("selectedOptionIds", List.of()));
        assertThat(availableSave.getResponse().getStatus()).isEqualTo(409);
        assertThat(availableSave.getResponse().getContentAsString()).contains("STEP_NOT_ACTIVE");

        // Completing the whole session early is refused.
        MvcResult earlyComplete = SessionTestSupport.complete(mockMvc, scenario.invitationToken());
        assertThat(earlyComplete.getResponse().getStatus()).isEqualTo(409);
    }

    @Test
    void clientTimestampsNeverDriveTheAuthoritativeTimers() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);
        SessionTestSupport.accept(mockMvc, scenario.invitationToken());

        // A manipulated start request carrying fake timestamps is ignored:
        // the server derives the deadline from the snapshot durations.
        MvcResult started = JobTestSupport.postJson(mockMvc, null,
                SessionTestSupport.RUNTIME + scenario.invitationToken() + "/start",
                Map.of("startedAt", "2000-01-01T00:00:00",
                        "expiresAt", "2099-01-01T00:00:00"));
        assertThat(started.getResponse().getStatus()).isEqualTo(200);
        JsonNode state = JobTestSupport.bodyOf(started);

        // Expected deadline: 600s + 300s of steps + 2×300s allowance.
        java.time.LocalDateTime startedAt =
                java.time.LocalDateTime.parse(state.get("startedAt").asText());
        java.time.LocalDateTime expiresAt =
                java.time.LocalDateTime.parse(state.get("expiresAt").asText());
        assertThat(java.time.Duration.between(startedAt, expiresAt).getSeconds())
                .isEqualTo(600 + 300 + 2 * 300);
        assertThat(startedAt.getYear()).isNotEqualTo(2000);
    }

    @Test
    void revokedInvitationsAndForeignTenantsStayLockedOut() throws Exception {
        Scenario scenario = SessionTestSupport.twoStepScenario(mockMvc);

        // Revoked before acceptance → the runtime is unreachable.
        MvcResult invitations = JobTestSupport.getJson(mockMvc, scenario.tenant().token(),
                "/api/v1/orgs/" + scenario.tenant().orgId() + "/applications/"
                        + scenario.applicationId() + "/invitations");
        String invitationId = JobTestSupport.bodyOf(invitations).get(0).get("id").asText();
        JobTestSupport.postJson(mockMvc, scenario.tenant().token(),
                "/api/v1/orgs/" + scenario.tenant().orgId() + "/invitations/" + invitationId
                        + "/revoke", Map.of());
        MvcResult revoked = SessionTestSupport.state(mockMvc, scenario.invitationToken());
        assertThat(revoked.getResponse().getStatus()).isEqualTo(410);
        assertThat(revoked.getResponse().getContentAsString()).contains("INVITATION_REVOKED");

        // Second tenant with an accepted session of their own.
        Scenario foreign = SessionTestSupport.twoStepScenario(mockMvc);
        SessionTestSupport.accept(mockMvc, foreign.invitationToken());

        // Tenant A cannot inspect tenant B's application session.
        MvcResult crossTenant = JobTestSupport.getJson(mockMvc, scenario.tenant().token(),
                "/api/v1/orgs/" + scenario.tenant().orgId() + "/applications/"
                        + foreign.applicationId() + "/session");
        assertThat(crossTenant.getResponse().getStatus()).isEqualTo(404);

        // Anonymous recruiters cannot inspect anything.
        MvcResult anonymous = JobTestSupport.getJson(mockMvc, null,
                "/api/v1/orgs/" + foreign.tenant().orgId() + "/applications/"
                        + foreign.applicationId() + "/session");
        assertThat(anonymous.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void acceptanceWithoutAnActivePipelineDegradesHonestly() throws Exception {
        String suffix = String.valueOf(System.nanoTime());
        var tenant = JobTestSupport.newTenant(mockMvc, "nopipe-" + suffix + "@example.com",
                "No Pipeline Owner");
        String jobId = JobTestSupport.createJob(mockMvc, tenant, "Job without pipeline");
        JsonNode application = CandidateTestSupport.addCandidate(mockMvc, tenant, jobId,
                "nopipe-candidate-" + suffix + "@example.com", "No Pipeline Candidate");
        JsonNode invitation = CandidateTestSupport.invite(mockMvc, tenant,
                application.get("id").asText(), 7);
        String token = CandidateTestSupport.tokenOf(invitation);

        // Acceptance still works but reports no assessment.
        JsonNode accepted = SessionTestSupport.accept(mockMvc, token);
        assertThat(accepted.get("assessmentReady").asBoolean()).isFalse();

        // The runtime answers with an honest "not ready" conflict.
        MvcResult state = SessionTestSupport.state(mockMvc, token);
        assertThat(state.getResponse().getStatus()).isEqualTo(409);
        assertThat(state.getResponse().getContentAsString()).contains("SESSION_NOT_READY");
    }
}
