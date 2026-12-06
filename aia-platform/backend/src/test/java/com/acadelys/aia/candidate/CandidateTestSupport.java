package com.acadelys.aia.candidate;

import com.acadelys.aia.job.JobTestSupport;
import com.acadelys.aia.job.JobTestSupport.TenantSession;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Helpers for driving the candidate/application/invitation API in tests. */
public final class CandidateTestSupport {

    private CandidateTestSupport() {
    }

    /** Adds a candidate to a job; returns the created application response. */
    public static JsonNode addCandidate(MockMvc mockMvc, TenantSession session, String jobId,
            String email, String fullName) throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/jobs/" + jobId + "/applications",
                Map.of("email", email, "fullName", fullName));
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Application creation failed: "
                    + result.getResponse().getContentAsString());
        }
        return JobTestSupport.bodyOf(result);
    }

    /** Creates an invitation; returns the full response (with invitationUrl). */
    public static JsonNode invite(MockMvc mockMvc, TenantSession session, String applicationId,
            Integer expiresInDays) throws Exception {
        MvcResult result = JobTestSupport.postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/applications/" + applicationId + "/invitations",
                expiresInDays == null ? Map.of() : Map.of("expiresInDays", expiresInDays));
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Invitation creation failed: "
                    + result.getResponse().getContentAsString());
        }
        return JobTestSupport.bodyOf(result);
    }

    /** Extracts the raw token from an invitation URL. */
    public static String tokenOf(JsonNode invitation) {
        String url = invitation.get("invitationUrl").asText();
        return url.substring(url.lastIndexOf('/') + 1);
    }
}
