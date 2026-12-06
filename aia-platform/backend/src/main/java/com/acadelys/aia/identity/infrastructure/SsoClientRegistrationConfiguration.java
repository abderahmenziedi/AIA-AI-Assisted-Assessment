package com.acadelys.aia.identity.infrastructure;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.util.StringUtils;

/**
 * Builds the {@link ClientRegistrationRepository} for SSO (B4) — the OAuth2
 * Client registrations used by the Spring Security authorization-code flow.
 *
 * <p>Only exists when SSO is enabled, and only registers providers whose
 * client credentials are configured (see {@link SsoProperties}). With no
 * providers registered the OAuth2 endpoints 404 cleanly and the SPA hides
 * the SSO buttons.</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "aia.security.sso", name = "enabled", havingValue = "true")
public class SsoClientRegistrationConfiguration {

    @Bean
    public ClientRegistrationRepository ssoClientRegistrationRepository(SsoProperties properties) {
        List<ClientRegistration> registrations = new ArrayList<>(2);
        if (properties.google() != null && properties.google().isConfigured()) {
            registrations.add(google(properties.google()));
        }
        if (properties.microsoft() != null && properties.microsoft().isConfigured()) {
            registrations.add(microsoft(properties.microsoft()));
        }
        return new InMemoryClientRegistrationRepository(registrations);
    }

    private static ClientRegistration google(SsoProperties.SsoProviderConfig config) {
        return ClientRegistration.withRegistrationId("google")
                .clientId(config.clientId())
                .clientSecret(config.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/google")
                .scope("openid", "email", "profile")
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .tokenUri("https://oauth2.googleapis.com/token")
                .userInfoUri("https://www.googleapis.com/oauth2/v3/userinfo")
                .userNameAttributeName("sub")
                .jwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
                .clientName("Google")
                .build();
    }

    private static ClientRegistration microsoft(SsoProperties.SsoProviderConfig config) {
        String tenant = StringUtils.hasText(config.tenant()) ? config.tenant() : "common";
        return ClientRegistration.withRegistrationId("microsoft")
                .clientId(config.clientId())
                .clientSecret(config.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("{baseUrl}/login/oauth2/code/microsoft")
                .scope("openid", "email", "profile")
                .authorizationUri("https://login.microsoftonline.com/" + tenant + "/oauth2/v2.0/authorize")
                .tokenUri("https://login.microsoftonline.com/" + tenant + "/oauth2/v2.0/token")
                .userInfoUri("https://graph.microsoft.com/oidc/userinfo")
                .userNameAttributeName("sub")
                .jwkSetUri("https://login.microsoftonline.com/" + tenant + "/discovery/v2.0/keys")
                .clientName("Microsoft")
                .build();
    }
}
