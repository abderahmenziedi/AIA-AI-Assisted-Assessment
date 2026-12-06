package com.acadelys.aia;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Smoke test: the full application context (web, security, JPA + Flyway on
 * H2, WebSocket, messaging and storage wiring) starts cleanly.
 */
@SpringBootTest
@ActiveProfiles("test")
class AiaApplicationTests {

    @Test
    void contextLoads() {
        // Passing means all configuration wiring is valid.
    }
}
