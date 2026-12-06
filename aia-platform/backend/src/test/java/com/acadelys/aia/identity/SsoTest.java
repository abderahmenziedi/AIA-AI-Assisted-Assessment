package com.acadelys.aia.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditLogRepository;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.identity.application.AuthService;
import com.acadelys.aia.identity.domain.AuthProvider;
import com.acadelys.aia.identity.domain.User;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * SSO (B4): provider discovery, OAuth2 authorization initiation, and the
 * verified-email account linking bridge that runs after the OAuth2 callback.
 */
@SpringBootTest(properties = {
        "aia.security.sso.enabled=true",
        "aia.security.sso.frontend-redirect-uri=http://localhost:4200/auth/sso-callback",
        "aia.security.sso.google.client-id=test-google-client",
        "aia.security.sso.google.client-secret=test-google-secret",
        "aia.security.sso.microsoft.client-id=test-ms-client",
        "aia.security.sso.microsoft.client-secret=test-ms-secret",
        "aia.security.sso.microsoft.tenant=common"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SsoTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuthService authService;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Test
    void providersEndpointListsConfiguredProviders() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/sso/providers")).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        var body = AuthTestSupport.bodyOf(result);
        assertThat(body.isArray()).isTrue();
        assertThat(body.size()).isEqualTo(2);
        assertThat(body.toString()).contains("google").contains("microsoft");
    }

    @Test
    void oauth2AuthorizationRedirectsToTheProviderAuthority() throws Exception {
        MvcResult google = mockMvc.perform(get("/oauth2/authorization/google")).andReturn();
        assertThat(google.getResponse().getStatus()).isEqualTo(302);
        assertThat(google.getResponse().getHeader("Location")).startsWith("https://accounts.google.com/");

        MvcResult microsoft = mockMvc.perform(get("/oauth2/authorization/microsoft")).andReturn();
        assertThat(microsoft.getResponse().getStatus()).isEqualTo(302);
        assertThat(microsoft.getResponse().getHeader("Location"))
                .startsWith("https://login.microsoftonline.com/");
    }

    @Test
    void newSsoIdentityRegistersBootstrapsOrgAndSucceedsAudited() {
        AuthService.AuthSession session = authService.ssoLinkAndOpenSession(
                "sso-new@example.com", "Ada Vision", AuthProvider.GOOGLE, "sub-api-new", "127.0.0.1");

        assertThat(session.accessToken()).isNotBlank();
        assertThat(session.rawRefreshToken()).isNotBlank();
        User user = userRepository.findByEmail("sso-new@example.com").orElseThrow();
        assertThat(user.getAuthProvider()).isEqualTo(AuthProvider.GOOGLE);
        assertThat(user.getAuthProviderSubject()).isEqualTo("sub-api-new");
        assertThat(user.isSsoAccount()).isTrue();
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.SSO_REGISTERED))
                .anyMatch(entry -> user.getId().equals(entry.getActorUserId()));
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.SSO_LOGIN_SUCCESS))
                .anyMatch(entry -> user.getId().equals(entry.getActorUserId()));
    }

    @Test
    void repeatedSsoSignInReusesTheAccount() {
        authService.ssoLinkAndOpenSession(
                "sso-again@example.com", "Re", AuthProvider.MICROSOFT, "sub-again", "127.0.0.1");
        User first = userRepository.findByEmail("sso-again@example.com").orElseThrow();

        AuthService.AuthSession second = authService.ssoLinkAndOpenSession(
                "sso-again@example.com", "Re", AuthProvider.MICROSOFT, "sub-again", "127.0.0.1");

        assertThat(second.user().getId()).isEqualTo(first.getId());
        List<User> matches = userRepository.findAll().stream()
                .filter(user -> "sso-again@example.com".equals(user.getEmail()))
                .toList();
        assertThat(matches).hasSize(1);
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.SSO_LOGIN_SUCCESS))
                .anyMatch(entry -> first.getId().equals(entry.getActorUserId()));
    }

    @Test
    void passwordLoginForSsoAccountIsRejectedWithoutEnumeration() throws Exception {
        authService.ssoLinkAndOpenSession(
                "sso-pswd@example.com", "No Pwd", AuthProvider.GOOGLE, "sub-pswd", "127.0.0.1");

        MvcResult login = AuthTestSupport.login(mockMvc, "sso-pswd@example.com", "some-password-123");

        assertThat(login.getResponse().getStatus()).isEqualTo(401);
        assertThat(AuthTestSupport.bodyOf(login).get("error").get("code").asText())
                .isEqualTo("INVALID_CREDENTIALS");
    }

    @Test
    void providerSubjectCannotMoveToAnotherEmail() {
        authService.ssoLinkAndOpenSession(
                "sso-orig@example.com", "Orig", AuthProvider.GOOGLE, "sub-drift", "127.0.0.1");

        assertThatThrownBy(() -> authService.ssoLinkAndOpenSession(
                "sso-drifted@example.com", "Drifted", AuthProvider.GOOGLE, "sub-drift", "127.0.0.1"))
                .isInstanceOf(ApiException.class)
                .satisfies(exception -> {
                    assertThat(((ApiException) exception).getStatus().value()).isEqualTo(409);
                    assertThat(((ApiException) exception).getCode()).isEqualTo(ErrorCodes.SSO_IDENTITY_CONFLICT);
                });
        assertThat(auditLogRepository.findByActionOrderByIdDesc(AuditActions.SSO_LINK_CONFLICT))
                .anyMatch(entry -> entry.getMetadataJson().contains("sub-drift"));
    }

    @Test
    void inactiveAccountCannotSignInViaSso() {
        authService.ssoLinkAndOpenSession(
                "sso-blocked@example.com", "Blocked", AuthProvider.MICROSOFT, "sub-blocked", "127.0.0.1");
        User user = userRepository.findByEmail("sso-blocked@example.com").orElseThrow();
        user.suspend(LocalDateTime.now());
        userRepository.save(user);

        assertThatThrownBy(() -> authService.ssoLinkAndOpenSession(
                "sso-blocked@example.com", "Blocked", AuthProvider.MICROSOFT, "sub-blocked", "127.0.0.1"))
                .isInstanceOf(ApiException.class)
                .satisfies(exception -> {
                    assertThat(((ApiException) exception).getStatus().value()).isEqualTo(403);
                    assertThat(((ApiException) exception).getCode()).isEqualTo(ErrorCodes.ACCOUNT_INACTIVE);
                });
    }
}
