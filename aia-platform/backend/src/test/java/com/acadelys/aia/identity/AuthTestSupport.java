package com.acadelys.aia.identity;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.Cookie;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Shared helpers for driving the authentication API in tests.
 */
public final class AuthTestSupport {

    /** Name of the refresh cookie (mirrors aia.security.refresh.cookie-name). */
    public static final String REFRESH_COOKIE = "aia_refresh";
    /** Password satisfying the default policy. */
    public static final String VALID_PASSWORD = "correct-horse-7-battery";

    private static final ObjectMapper JSON = new ObjectMapper();

    private AuthTestSupport() {
    }

    public static MvcResult register(MockMvc mockMvc, String email, String password, String fullName)
            throws Exception {
        return mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(
                                java.util.Map.of("email", email, "password", password, "fullName", fullName))))
                .andReturn();
    }

    public static MvcResult login(MockMvc mockMvc, String email, String password) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(JSON.writeValueAsString(java.util.Map.of("email", email, "password", password))))
                .andReturn();
    }

    public static String accessTokenOf(MvcResult result) throws Exception {
        JsonNode body = JSON.readTree(result.getResponse().getContentAsString());
        return body.get("accessToken").asText();
    }

    public static JsonNode bodyOf(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString());
    }

    public static Cookie refreshCookieOf(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie(REFRESH_COOKIE);
        if (cookie == null) {
            throw new AssertionError("Expected the response to set the refresh cookie.");
        }
        return cookie;
    }
}
