package com.acadelys.aia.identity;

import static org.assertj.core.api.Assertions.assertThat;

import com.acadelys.aia.identity.domain.User;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * Registration flow: validation, normalization, enumeration posture,
 * Argon2id hashing (no plaintext at rest) and workspace bootstrap.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RegistrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private UserRepository userRepository;

    @Test
    void validRegistrationCreatesUserOrganizationAndSession() throws Exception {
        MvcResult result = AuthTestSupport.register(
                mockMvc, "reg-valid@example.com", AuthTestSupport.VALID_PASSWORD, "Reg Valid");

        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        var body = AuthTestSupport.bodyOf(result);
        assertThat(body.get("accessToken").asText()).isNotBlank();
        assertThat(body.get("tokenType").asText()).isEqualTo("Bearer");
        assertThat(body.get("user").get("email").asText()).isEqualTo("reg-valid@example.com");
        assertThat(body.get("user").has("passwordHash")).isFalse();

        String setCookie = result.getResponse().getHeader("Set-Cookie");
        assertThat(setCookie).contains(AuthTestSupport.REFRESH_COOKIE + "=")
                .contains("HttpOnly")
                .contains("SameSite=Strict")
                .contains("Path=/api/v1/auth");
    }

    @Test
    void duplicateEmailIsRejectedWithGenericConflict() throws Exception {
        AuthTestSupport.register(mockMvc, "reg-dup@example.com", AuthTestSupport.VALID_PASSWORD, "First");
        MvcResult second = AuthTestSupport.register(
                mockMvc, "reg-dup@example.com", AuthTestSupport.VALID_PASSWORD, "Second");

        assertThat(second.getResponse().getStatus()).isEqualTo(409);
        var body = AuthTestSupport.bodyOf(second);
        assertThat(body.get("error").get("code").asText()).isEqualTo("REGISTRATION_REJECTED");
        // Generic message: must not confirm the address is registered.
        assertThat(body.get("error").get("message").asText()).doesNotContainIgnoringCase("already");
    }

    @Test
    void invalidEmailFailsValidation() throws Exception {
        MvcResult result = AuthTestSupport.register(
                mockMvc, "not-an-email", AuthTestSupport.VALID_PASSWORD, "Bad Email");

        assertThat(result.getResponse().getStatus()).isEqualTo(422);
    }

    @Test
    void weakPasswordFailsPolicyWithFieldErrors() throws Exception {
        MvcResult result = AuthTestSupport.register(mockMvc, "reg-weak@example.com", "short", "Weak Pass");

        assertThat(result.getResponse().getStatus()).isEqualTo(422);
        var body = AuthTestSupport.bodyOf(result);
        assertThat(body.get("error").get("fields").toString())
                .contains("PASSWORD_TOO_SHORT")
                .contains("PASSWORD_NEEDS_DIGIT");
    }

    @Test
    void emailIsNormalizedAndLoginIsCaseInsensitive() throws Exception {
        AuthTestSupport.register(mockMvc, "Reg-CASE@Example.COM",
                AuthTestSupport.VALID_PASSWORD, "Case Test");

        User stored = userRepository.findByEmail("reg-case@example.com").orElseThrow();
        assertThat(stored.getEmail()).isEqualTo("reg-case@example.com");

        MvcResult login = AuthTestSupport.login(mockMvc, "REG-case@example.com",
                AuthTestSupport.VALID_PASSWORD);
        assertThat(login.getResponse().getStatus()).isEqualTo(200);
    }

    @Test
    void passwordIsStoredAsArgon2idHashNeverPlaintext() throws Exception {
        String password = "plain-text-password-9";
        AuthTestSupport.register(mockMvc, "reg-hash@example.com", password, "Hash Test");

        User stored = userRepository.findByEmail("reg-hash@example.com").orElseThrow();
        assertThat(stored.getPasswordHash())
                .startsWith("$argon2id$")
                .doesNotContain(password);
    }
}
