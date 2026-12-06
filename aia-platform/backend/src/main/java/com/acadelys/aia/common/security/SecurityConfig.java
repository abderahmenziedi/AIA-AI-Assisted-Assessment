package com.acadelys.aia.common.security;

import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * Security configuration (architecture doc §18, ADR-13).
 *
 * <p>Deny-by-default, stateless JWT authentication:</p>
 * <ul>
 *   <li>{@link JwtAuthenticationFilter} authenticates Bearer access tokens;</li>
 *   <li>{@link OrganizationContextFilter} validates the tenant addressed by
 *       {@code /api/v1/orgs/{id}/**} against the user's memberships and
 *       attaches permission authorities for {@code @PreAuthorize};</li>
 *   <li>public endpoints are the explicit allowlist below (register, login,
 *       refresh, health, API docs, WS handshake) — everything else requires
 *       authentication.</li>
 * </ul>
 *
 * <p>CSRF: the API is stateless and authenticated by the Authorization
 * header, which browsers never attach cross-site. The single cookie-driven
 * endpoint family ({@code /api/v1/auth/*} carrying the HttpOnly refresh
 * cookie) is protected by {@code SameSite=Strict} on the cookie plus the
 * strict CORS origin allowlist; the refresh response is only useful to a
 * client that can read the response body (blocked cross-origin by CORS).</p>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final List<String> allowedOrigins;
    private final JwtAuthenticationFilter jwtAuthenticationFilter;
    private final OrganizationContextFilter organizationContextFilter;
    private final ApiAuthenticationEntryPoint authenticationEntryPoint;
    private final List<SecurityFilterChainCustomizer> securityCustomizers;

    public SecurityConfig(
            @Value("${aia.cors.allowed-origins}") List<String> allowedOrigins,
            JwtAuthenticationFilter jwtAuthenticationFilter,
            OrganizationContextFilter organizationContextFilter,
            ApiAuthenticationEntryPoint authenticationEntryPoint,
            List<SecurityFilterChainCustomizer> securityCustomizers) {
        this.allowedOrigins = List.copyOf(allowedOrigins);
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.organizationContextFilter = organizationContextFilter;
        this.authenticationEntryPoint = authenticationEntryPoint;
        this.securityCustomizers = List.copyOf(securityCustomizers);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .exceptionHandling(handling -> handling.authenticationEntryPoint(authenticationEntryPoint))
                .authorizeHttpRequests(requests -> requests
                        .requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll()
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // Public authentication endpoints (rate limited via Redis).
                        .requestMatchers("/api/v1/auth/register", "/api/v1/auth/login", "/api/v1/auth/refresh")
                        .permitAll()
                        // Logout is authenticated by the refresh cookie itself:
                        // the browser client never attaches Bearer tokens to
                        // /auth/*, and an expired access token must not trap
                        // the session. Revocation is scoped to the cookie's
                        // own family, so permitting it is safe.
                        .requestMatchers("/api/v1/auth/logout").permitAll()
                        // SSO provider discovery (B4): public, returns [] when
                        // SSO is disabled or no provider is configured.
                        .requestMatchers("/api/v1/auth/sso/providers").permitAll()
                        // SSO OAuth2 endpoints (B4): initiation, callback and
                        // the generated fallback login page. Must be ordered
                        // before anyRequest() so later authorizeHttpRequests
                        // contributions cannot be swallowed. They resolve to
                        // 404 when SSO is disabled or a provider is unconfigured.
                        .requestMatchers("/oauth2/authorization/**", "/login/oauth2/code/**", "/login").permitAll()
                        // Public candidate invitation surface: the single-use
                        // invitation token IS the credential (rate limited per
                        // IP; unknown tokens 404 without existence hints).
                        .requestMatchers("/api/v1/candidate/invitations/**").permitAll()
                        // Public candidate assessment runtime (P7): keyed by
                        // the consumed invitation token — same credential
                        // model, resolved by hash on every request.
                        .requestMatchers("/api/v1/candidate/sessions/**").permitAll()
                        // Public candidate live-room entry: keyed by the invitation
                        // token in a header, resolved by the same rules as sessions.
                        .requestMatchers("/api/v1/candidate/live-interviews/**").permitAll()
                        // Handshake only; the STOMP CONNECT frame is authenticated
                        // by WebSocketAuthChannelInterceptor.
                        .requestMatchers("/ws/**").permitAll()
                        .anyRequest().authenticated())
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(organizationContextFilter, JwtAuthenticationFilter.class);
        // Modules (identity/SSO) contribute their own chain rules here.
        for (SecurityFilterChainCustomizer customizer : securityCustomizers) {
            customizer.customize(http);
        }
        return http.build();
    }

    /** Argon2id with Spring Security's audited default parameters. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Request-Id"));
        configuration.setExposedHeaders(List.of("X-Request-Id"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
