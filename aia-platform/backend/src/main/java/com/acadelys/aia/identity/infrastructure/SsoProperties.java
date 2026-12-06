package com.acadelys.aia.identity.infrastructure;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.StringUtils;

/**
 * SSO (B4) configuration {@code aia.security.sso.*}.
 *
 * <p>Providers are opt-in per environment: a provider is registered only when
 * its client credentials are present (client ids/secrets ALWAYS come from the
 * environment — never committed). {@code frontendRedirectUri} is where the
 * OAuth2 callback sends the browser after a successful (or failed) sign-in;
 * the SPA resumes the session from the refresh cookie it just received.</p>
 *
 * @param enabled            master switch (default {@code false})
 * @param frontendRedirectUri SPA route that resumes the session
 * @param google             Google client credentials
 * @param microsoft          Microsoft Entra client credentials + tenant
 */
@ConfigurationProperties(prefix = "aia.security.sso")
public record SsoProperties(
        boolean enabled,
        @DefaultValue("http://localhost:4200/auth/sso-callback") String frontendRedirectUri,
        SsoProviderConfig google,
        SsoProviderConfig microsoft) {

    public record SsoProviderConfig(
            String clientId,
            String clientSecret,
            @DefaultValue("common") String tenant) {

        /** A provider needs BOTH credentials before it can be registered. */
        public boolean isConfigured() {
            return StringUtils.hasText(clientId) && StringUtils.hasText(clientSecret);
        }
    }

    /** Sign-in provider ids actually available; empty whenever SSO is off. */
    public List<String> enabledProviders() {
        if (!enabled) {
            return List.of();
        }
        List<String> providers = new ArrayList<>(2);
        if (google != null && google.isConfigured()) {
            providers.add("google");
        }
        if (microsoft != null && microsoft.isConfigured()) {
            providers.add("microsoft");
        }
        return providers;
    }
}
