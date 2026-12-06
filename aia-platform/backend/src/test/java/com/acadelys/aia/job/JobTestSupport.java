package com.acadelys.aia.job;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.acadelys.aia.identity.AuthTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/** Helpers for driving the job/pipeline API in tests. */
public final class JobTestSupport {

    private static final ObjectMapper JSON = new ObjectMapper();

    private JobTestSupport() {
    }

    /** An authenticated owner and their organization. */
    public record TenantSession(String token, String orgId) {
    }

    /** Registers a fresh user; returns their token and organization ULID. */
    public static TenantSession newTenant(MockMvc mockMvc, String email, String name) throws Exception {
        MvcResult registered = AuthTestSupport.register(mockMvc, email, AuthTestSupport.VALID_PASSWORD, name);
        String token = AuthTestSupport.accessTokenOf(registered);
        MvcResult me = mockMvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token))
                .andReturn();
        String orgId = AuthTestSupport.bodyOf(me).get("organizations").get(0).get("id").asText();
        return new TenantSession(token, orgId);
    }

    public static MvcResult postJson(MockMvc mockMvc, String token, String url, Object body) throws Exception {
        var request = post(url).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request).andReturn();
    }

    public static MvcResult putJson(MockMvc mockMvc, String token, String url, Object body) throws Exception {
        return mockMvc.perform(put(url).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    public static MvcResult patchJson(MockMvc mockMvc, String token, String url, Object body) throws Exception {
        return mockMvc.perform(patch(url).contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(body))
                        .header("Authorization", "Bearer " + token))
                .andReturn();
    }

    public static MvcResult getJson(MockMvc mockMvc, String token, String url) throws Exception {
        var request = get(url);
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return mockMvc.perform(request).andReturn();
    }

    public static MvcResult deleteJson(MockMvc mockMvc, String token, String url) throws Exception {
        return mockMvc.perform(delete(url).header("Authorization", "Bearer " + token)).andReturn();
    }

    /** Creates a job and returns its public id. */
    public static String createJob(MockMvc mockMvc, TenantSession session, String title) throws Exception {
        MvcResult result = postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/jobs", Map.of("title", title));
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Job creation failed: " + result.getResponse().getContentAsString());
        }
        return bodyOf(result).get("id").asText();
    }

    /** Creates a pipeline for a job and returns its public id. */
    public static String createPipeline(MockMvc mockMvc, TenantSession session, String jobId, String name)
            throws Exception {
        MvcResult result = postJson(mockMvc, session.token(),
                "/api/v1/orgs/" + session.orgId() + "/jobs/" + jobId + "/pipelines", Map.of("name", name));
        if (result.getResponse().getStatus() != 201) {
            throw new AssertionError("Pipeline creation failed: " + result.getResponse().getContentAsString());
        }
        return bodyOf(result).get("id").asText();
    }

    /** A minimal valid step payload. */
    public static Map<String, Object> step(String type, String title, int durationSec) {
        return Map.of("type", type, "title", title, "durationSec", durationSec);
    }

    public static JsonNode bodyOf(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }
}
