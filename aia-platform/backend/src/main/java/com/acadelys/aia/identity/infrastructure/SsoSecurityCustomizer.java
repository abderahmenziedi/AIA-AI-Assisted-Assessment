package com.acadelys.aia.identity.infrastructure;

import com.acadelys.aia.common.security.SecurityFilterChainCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.client.OAuth2LoginConfigurer;
import org.springframework.stereotype.Component;

/**
 * Wires the SSO authorization-code flow (B4) into the application's single
 * {@code SecurityFilterChain} — present only when SSO is enabled.
 *
 * <p>The OAuth2 endpoints ({@code /oauth2/authorization/*} for initiation,
 * {@code /login/oauth2/code/*} for the callback, {@code /login} for the
 * generated fallback page) are permitAll in {@code SecurityConfig}, ordered
 * before {@code anyRequest().authenticated()}; everything else keeps the
 * strict deny-by-default posture. OAuth2 state is carried by the default
 * session-scoped request repository (the pipeline stays session-free for
 * authentication; the servlet container session is only ever used to hold
 * the in-flight authorize request). The API's JSON 401 entry point is
 * untouched: {@link OAuth2LoginConfigurer} registers a redirect to the
 * generated login page for browser HTML requests only, so unauthenticated
 * JSON API calls keep returning the ApiAuthenticationEntryPoint.</p>
 */
@Component
@ConditionalOnProperty(prefix = "aia.security.sso", name = "enabled", havingValue = "true")
public class SsoSecurityCustomizer implements SecurityFilterChainCustomizer {

    private final SsoAuthenticationSuccessHandler successHandler;
    private final SsoAuthenticationFailureHandler failureHandler;

    public SsoSecurityCustomizer(SsoAuthenticationSuccessHandler successHandler,
            SsoAuthenticationFailureHandler failureHandler) {
        this.successHandler = successHandler;
        this.failureHandler = failureHandler;
    }

    @Override
    public void customize(HttpSecurity http) throws Exception {
        http.oauth2Login(oauth2 -> oauth2
                .successHandler(successHandler)
                .failureHandler(failureHandler));
    }
}
