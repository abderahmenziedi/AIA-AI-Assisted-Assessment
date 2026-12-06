package com.acadelys.aia.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.identity.domain.User;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Login flow: credential verification, status gating, enumeration-safe
 * failures, audit trail and access to {@code GET /me}.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoginTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void correctCredentialsAuthenticateAndMeReturnsMemberships() throws Exception {
        AuthTestSupport.register(mockMvc, "login-ok@example.com", AuthTestSupport.VALID_PASSWORD, "Login Ok");
        MvcResult login = AuthTestSupport.login(mockMvc, "login-ok@example.com", AuthTestSupport.VALID_PASSWORD);
        assertThat(login.getResponse().getStatus()).isEqualTo(200);

        String token = AuthTestSupport.accessTokenOf(login);
        MvcResult me = mockMvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token))
                .andReturn();
        assertThat(me.getResponse().getStatus()).isEqualTo(200);
        var body = AuthTestSupport.bodyOf(me);
        assertThat(body.get("email").asText()).isEqualTo("login-ok@example.com");
        assertThat(body.get("organizations")).hasSize(1);
        assertThat(body.get("organizations").get(0).get("role").asText()).isEqualTo("OWNER");
        assertThat(body.toString()).doesNotContain("passwordHash").doesNotContain("$argon2");
    }

    @Test
    void wrongPasswordAndUnknownAccountReturnTheSameGenericError() throws Exception {
        AuthTestSupport.register(mockMvc, "login-wrong@example.com", AuthTestSupport.VALID_PASSWORD, "Login W");

        MvcResult wrongPassword = AuthTestSupport.login(mockMvc, "login-wrong@example.com", "bad-password-1");
        MvcResult unknownAccount = AuthTestSupport.login(mockMvc, "login-nobody@example.com", "bad-password-1");

        assertThat(wrongPassword.getResponse().getStatus()).isEqualTo(401);
        assertThat(unknownAccount.getResponse().getStatus()).isEqualTo(401);
        // Identical code + message: account existence is not distinguishable.
        assertThat(AuthTestSupport.bodyOf(wrongPassword).get("error").get("message").asText())
                .isEqualTo(AuthTestSupport.bodyOf(unknownAccount).get("error").get("message").asText());
        assertThat(AuthTestSupport.bodyOf(wrongPassword).get("error").get("code").asText())
                .isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void suspendedAccountCannotLoginAndEventIsAudited() throws Exception {
        AuthTestSupport.register(mockMvc, "login-susp@example.com", AuthTestSupport.VALID_PASSWORD, "Susp");
        User user = userRepository.findByEmail("login-susp@example.com").orElseThrow();
        user.suspend(LocalDateTime.now());
        userRepository.save(user);

        MvcResult login = AuthTestSupport.login(mockMvc, "login-susp@example.com",
                AuthTestSupport.VALID_PASSWORD);

        assertThat(login.getResponse().getStatus()).isEqualTo(403);
        assertThat(AuthTestSupport.bodyOf(login).get("error").get("code").asText()).isEqualTo("ACCOUNT_INACTIVE");
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.ACCOUNT_SUSPENDED))
                .anyMatch(logEntry -> user.getId().equals(logEntry.getActorUserId()));
    }

    @Test
    void disabledAccountCannotLoginAndEventIsAudited() throws Exception {
        AuthTestSupport.register(mockMvc, "login-dis@example.com", AuthTestSupport.VALID_PASSWORD, "Dis");
        User user = userRepository.findByEmail("login-dis@example.com").orElseThrow();
        user.disable(LocalDateTime.now());
        userRepository.save(user);

        MvcResult login = AuthTestSupport.login(mockMvc, "login-dis@example.com",
                AuthTestSupport.VALID_PASSWORD);

        assertThat(login.getResponse().getStatus()).isEqualTo(403);
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.ACCOUNT_DISABLED))
                .anyMatch(logEntry -> user.getId().equals(logEntry.getActorUserId()));
    }

    @Test
    void loginEventsAreAudited() throws Exception {
        AuthTestSupport.register(mockMvc, "login-audit@example.com", AuthTestSupport.VALID_PASSWORD, "Audit");
        User user = userRepository.findByEmail("login-audit@example.com").orElseThrow();

        AuthTestSupport.login(mockMvc, "login-audit@example.com", AuthTestSupport.VALID_PASSWORD);
        AuthTestSupport.login(mockMvc, "login-audit@example.com", "wrong-password-1");

        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.LOGIN_SUCCESS))
                .anyMatch(logEntry -> user.getId().equals(logEntry.getActorUserId()));
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.LOGIN_FAILURE))
                .anyMatch(logEntry -> user.getId().equals(logEntry.getActorUserId()));
        // Failure metadata never contains the submitted password.
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.LOGIN_FAILURE))
                .allMatch(logEntry -> logEntry.getMetadataJson() == null
                        || !logEntry.getMetadataJson().contains("wrong-password-1"));
    }
}
