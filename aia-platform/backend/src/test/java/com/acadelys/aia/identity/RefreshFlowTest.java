package com.acadelys.aia.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditLogRepository;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Refresh-token lifecycle: rotation, expiry, revocation on logout, and
 * reuse detection with family invalidation (prompt §9–§11).
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RefreshFlowTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private MvcResult refreshWith(Cookie cookie) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/refresh").cookie(cookie)).andReturn();
    }

    @Test
    void validRefreshRotatesTheTokenAndIssuesANewAccessToken() throws Exception {
        MvcResult registered = AuthTestSupport.register(
                mockMvc, "rf-rotate@example.com", AuthTestSupport.VALID_PASSWORD, "Rotate");
        Cookie first = AuthTestSupport.refreshCookieOf(registered);

        MvcResult refreshed = refreshWith(first);
        assertThat(refreshed.getResponse().getStatus()).isEqualTo(200);
        Cookie second = AuthTestSupport.refreshCookieOf(refreshed);

        assertThat(second.getValue()).isNotEqualTo(first.getValue());
        assertThat(AuthTestSupport.accessTokenOf(refreshed)).isNotBlank();
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.TOKEN_REFRESH)).isNotEmpty();
    }

    @Test
    void reusedRefreshTokenRevokesTheWholeFamilyAndIsAudited() throws Exception {
        MvcResult registered = AuthTestSupport.register(
                mockMvc, "rf-reuse@example.com", AuthTestSupport.VALID_PASSWORD, "Reuse");
        Cookie first = AuthTestSupport.refreshCookieOf(registered);

        // Legitimate rotation, then replay of the rotated token (theft).
        Cookie second = AuthTestSupport.refreshCookieOf(refreshWith(first));
        MvcResult replay = refreshWith(first);

        assertThat(replay.getResponse().getStatus()).isEqualTo(401);
        assertThat(AuthTestSupport.bodyOf(replay).get("error").get("code").asText())
                .isEqualTo("INVALID_REFRESH_TOKEN");
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.TOKEN_REUSE_DETECTED)).isNotEmpty();

        // The whole family is dead: even the newest token is rejected.
        assertThat(refreshWith(second).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void expiredRefreshTokenIsRejected() throws Exception {
        MvcResult registered = AuthTestSupport.register(
                mockMvc, "rf-expired@example.com", AuthTestSupport.VALID_PASSWORD, "Expired");
        Cookie cookie = AuthTestSupport.refreshCookieOf(registered);

        jdbcTemplate.update("""
                UPDATE refresh_tokens SET expires_at = TIMESTAMPADD(DAY, -1, CURRENT_TIMESTAMP)
                WHERE user_id = (SELECT id FROM users WHERE email = 'rf-expired@example.com')
                """);

        assertThat(refreshWith(cookie).getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void refreshWithoutOrWithForgedCookieIsRejected() throws Exception {
        MvcResult noCookie = mockMvc.perform(post("/api/v1/auth/refresh")).andReturn();
        MvcResult forged = refreshWith(new Cookie(AuthTestSupport.REFRESH_COOKIE, "forged-token-value"));

        assertThat(noCookie.getResponse().getStatus()).isEqualTo(401);
        assertThat(forged.getResponse().getStatus()).isEqualTo(401);
    }

    @Test
    void logoutRevokesTheSessionAndSubsequentRefreshFails() throws Exception {
        MvcResult registered = AuthTestSupport.register(
                mockMvc, "rf-logout@example.com", AuthTestSupport.VALID_PASSWORD, "Logout");
        Cookie cookie = AuthTestSupport.refreshCookieOf(registered);
        String accessToken = AuthTestSupport.accessTokenOf(registered);

        MvcResult logout = mockMvc.perform(post("/api/v1/auth/logout")
                        .header("Authorization", "Bearer " + accessToken)
                        .cookie(cookie))
                .andReturn();

        assertThat(logout.getResponse().getStatus()).isEqualTo(204);
        // Cookie is cleared (Max-Age=0) and the family is revoked.
        assertThat(logout.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        assertThat(refreshWith(cookie).getResponse().getStatus()).isEqualTo(401);
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.LOGOUT)).isNotEmpty();
    }

    @Test
    void logoutWithCookieOnlyRevokesTheSession() throws Exception {
        // The real browser path: the frontend never attaches Bearer tokens to
        // /auth/* endpoints, so logout must authenticate via the cookie alone.
        MvcResult registered = AuthTestSupport.register(
                mockMvc, "rf-logout-cookie@example.com", AuthTestSupport.VALID_PASSWORD, "LogoutCookie");
        Cookie cookie = AuthTestSupport.refreshCookieOf(registered);

        MvcResult logout = mockMvc.perform(post("/api/v1/auth/logout").cookie(cookie)).andReturn();

        assertThat(logout.getResponse().getStatus()).isEqualTo(204);
        assertThat(logout.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        assertThat(refreshWith(cookie).getResponse().getStatus()).isEqualTo(401);
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.LOGOUT)).isNotEmpty();
    }

    @Test
    void logoutWithoutCookieIsAHarmlessNoOp() throws Exception {
        // Public endpoint: no cookie means nothing to revoke — still 204 with a
        // cleared-cookie header, and crucially no audit row (anti log-flooding).
        int auditsBefore = auditLogRepository.findByActionOrderByIdDesc(AuditActions.LOGOUT).size();

        MvcResult result = mockMvc.perform(post("/api/v1/auth/logout")).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(204);
        assertThat(result.getResponse().getHeader("Set-Cookie")).contains("Max-Age=0");
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.LOGOUT)).hasSize(auditsBefore);
    }
}
