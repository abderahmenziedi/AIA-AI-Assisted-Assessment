package com.acadelys.aia.infrastructure.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.identity.AuthTestSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/**
 * Redis-backed rate limiting against a real Redis (Testcontainers).
 * Skipped automatically when no Docker daemon is available.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Testcontainers(disabledWithoutDocker = true)
class RateLimitRedisTest {

    private static final int REDIS_PORT = 6379;
    private static final int LOGIN_IP_LIMIT = 3;

    @Container
    private static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7.4-alpine").withExposedPorts(REDIS_PORT);

    @DynamicPropertySource
    static void redisProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(REDIS_PORT));
        registry.add("aia.security.rate-limit.enabled", () -> "true");
        registry.add("aia.security.rate-limit.login-ip.limit", () -> String.valueOf(LOGIN_IP_LIMIT));
        registry.add("aia.security.rate-limit.login-ip.window", () -> "15m");
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void loginAttemptsBeyondTheIpLimitReturn429WithRetryAfter() throws Exception {
        for (int attempt = 0; attempt < LOGIN_IP_LIMIT; attempt++) {
            MvcResult allowed = AuthTestSupport.login(mockMvc, "rl@example.com", "wrong-password-1");
            assertThat(allowed.getResponse().getStatus()).isEqualTo(401);
        }

        MvcResult blocked = AuthTestSupport.login(mockMvc, "rl@example.com", "wrong-password-1");

        assertThat(blocked.getResponse().getStatus()).isEqualTo(429);
        assertThat(AuthTestSupport.bodyOf(blocked).get("error").get("code").asText()).isEqualTo("RATE_LIMITED");
        assertThat(blocked.getResponse().getHeader("Retry-After")).isNotBlank();
    }
}
