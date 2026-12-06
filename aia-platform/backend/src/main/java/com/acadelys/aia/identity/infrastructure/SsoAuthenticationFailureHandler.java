package com.acadelys.aia.identity.infrastructure;

import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.stereotype.Component;

/**
 * SSO provider-side or token-exchange failure (B4): the OAuth2 server refused
 * authorization (user cancelled consent, state mismatch, invalid token) before
 * any AIA account decision was made. The browser is redirected back to the
 * SPA callback with {@code ?sso=error}; no token ever reaches the client.
 */
@Component
public class SsoAuthenticationFailureHandler extends SimpleUrlAuthenticationFailureHandler {

    public SsoAuthenticationFailureHandler(SsoProperties properties) {
        super(properties.frontendRedirectUri() + "?sso=error");
    }
}
