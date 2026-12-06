package com.acadelys.aia.identity.api;

import com.acadelys.aia.common.security.CurrentContext;
import com.acadelys.aia.common.web.ClientIpResolver;
import com.acadelys.aia.identity.api.dto.AuthResponse;
import com.acadelys.aia.identity.api.dto.LoginRequest;
import com.acadelys.aia.identity.api.dto.RegisterRequest;
import com.acadelys.aia.identity.api.dto.UserDto;
import com.acadelys.aia.identity.application.AuthService;
import com.acadelys.aia.identity.infrastructure.RefreshCookieFactory;
import com.acadelys.aia.identity.infrastructure.SsoProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirements;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authentication endpoints. Register/login/refresh are public (rate limited
 * via Redis); logout is public too — it is authenticated by the refresh
 * cookie it revokes. The rotating refresh token is carried exclusively by an
 * HttpOnly cookie scoped to {@code /api/v1/auth}.
 */
@RestController
@RequestMapping("/api/v1/auth")
@SecurityRequirements // public: register/login/refresh are anonymous, logout is cookie-authenticated
@Tag(name = "Authentication", description = "Registration, login, token refresh and logout")
public class AuthController {

    private final AuthService authService;
    private final RefreshCookieFactory refreshCookieFactory;
    private final ClientIpResolver clientIpResolver;
    private final CurrentContext currentContext;
    private final SsoProperties ssoProperties;

    public AuthController(AuthService authService, RefreshCookieFactory refreshCookieFactory,
            ClientIpResolver clientIpResolver, CurrentContext currentContext, SsoProperties ssoProperties) {
        this.authService = authService;
        this.refreshCookieFactory = refreshCookieFactory;
        this.clientIpResolver = clientIpResolver;
        this.currentContext = currentContext;
        this.ssoProperties = ssoProperties;
    }

    @GetMapping("/sso/providers")
    @Operation(summary = "Discover enabled SSO providers",
            description = "Public list of sign-in provider ids configured server-side. Returns [] when SSO is "
                    + "disabled or no provider has client credentials, so the SPA can hide the SSO buttons.")
    public ResponseEntity<List<String>> ssoProviders() {
        return ResponseEntity.ok(ssoProperties.enabledProviders());
    }

    @PostMapping("/register")
    @Operation(summary = "Register a new account",
            description = "Creates the user, an initial organization with an OWNER membership, and opens a "
                    + "session (access token in body, rotating refresh token in an HttpOnly cookie).")
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Account created; session established"),
            @ApiResponse(responseCode = "409", description = "Registration rejected (generic, no enumeration)"),
            @ApiResponse(responseCode = "422", description = "Validation failed (email format, password policy)"),
            @ApiResponse(responseCode = "429", description = "Rate limit exceeded (per client IP)")})
    public ResponseEntity<AuthResponse> register(@Valid @RequestBody RegisterRequest request,
            HttpServletRequest httpRequest) {
        AuthService.AuthSession session = authService.register(
                request.email(), request.password(), request.fullName(), clientIpResolver.resolve(httpRequest));
        return respondWithSession(session, HttpStatus.CREATED);
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate with email and password",
            description = "Issues a short-lived JWT access token and starts a new refresh-token family.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "Authenticated"),
            @ApiResponse(responseCode = "401", description = "Invalid credentials (generic, no enumeration)"),
            @ApiResponse(responseCode = "403", description = "Account suspended or disabled"),
            @ApiResponse(responseCode = "429", description = "Rate limit exceeded (per IP and per account)")})
    public ResponseEntity<AuthResponse> login(@Valid @RequestBody LoginRequest request,
            HttpServletRequest httpRequest) {
        AuthService.AuthSession session = authService.login(
                request.email(), request.password(), clientIpResolver.resolve(httpRequest));
        return respondWithSession(session, HttpStatus.OK);
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate the refresh token and obtain a new access token",
            description = "Reads the HttpOnly refresh cookie. Every use rotates the token; reuse of a rotated "
                    + "token is treated as theft and revokes the whole session family.")
    @ApiResponses({
            @ApiResponse(responseCode = "200", description = "New access token and rotated refresh cookie"),
            @ApiResponse(responseCode = "401", description = "Missing, invalid, expired, revoked or reused token"),
            @ApiResponse(responseCode = "429", description = "Rate limit exceeded (per client IP)")})
    public ResponseEntity<AuthResponse> refresh(HttpServletRequest httpRequest) {
        String rawToken = refreshCookieFactory.read(httpRequest).orElse(null);
        AuthService.AuthSession session = authService.refresh(rawToken, clientIpResolver.resolve(httpRequest));
        return respondWithSession(session, HttpStatus.OK);
    }

    @PostMapping("/logout")
    @Operation(summary = "Terminate the current session",
            description = "Revokes the refresh-token family identified by the HttpOnly cookie and clears it. "
                    + "Public by design: the cookie is the credential being revoked, so no Bearer token is "
                    + "required. Already-issued access tokens remain technically valid until their short "
                    + "expiry (documented trade-off; server-side revocation via token_version exists for "
                    + "account-level events).")
    @ApiResponses({
            @ApiResponse(responseCode = "204", description = "Session revoked (or no session present)")})
    public ResponseEntity<Void> logout(HttpServletRequest httpRequest) {
        String rawToken = refreshCookieFactory.read(httpRequest).orElse(null);
        authService.logout(rawToken, currentContext.user().orElse(null), clientIpResolver.resolve(httpRequest));
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, refreshCookieFactory.clear().toString())
                .build();
    }

    private ResponseEntity<AuthResponse> respondWithSession(AuthService.AuthSession session, HttpStatus status) {
        return ResponseEntity.status(status)
                .header(HttpHeaders.SET_COOKIE, refreshCookieFactory.create(session.rawRefreshToken()).toString())
                .body(AuthResponse.bearer(
                        session.accessToken(), session.expiresInSeconds(), UserDto.from(session.user())));
    }
}
