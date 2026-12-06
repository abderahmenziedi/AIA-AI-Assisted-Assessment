package com.acadelys.aia.identity.application;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.AuthenticatedUser;
import com.acadelys.aia.common.security.port.OrganizationBootstrap;
import com.acadelys.aia.identity.domain.AuthProvider;
import com.acadelys.aia.identity.domain.User;
import com.acadelys.aia.identity.domain.UserStatus;
import com.acadelys.aia.identity.infrastructure.JwtService;
import com.acadelys.aia.identity.infrastructure.UserRepository;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import com.acadelys.aia.infrastructure.ratelimit.RateLimiterService;

/**
 * Authentication orchestration: registration, login, refresh rotation with
 * reuse detection, and logout (architecture doc §8, prompt §6–§11).
 *
 * <p>Account-enumeration posture: login failures return one generic
 * {@code INVALID_CREDENTIALS} regardless of whether the account exists (with
 * a constant-cost Argon2id verification for unknown emails), and duplicate
 * registration returns a generic {@code REGISTRATION_REJECTED} without
 * confirming the address is taken. Both endpoint families are rate limited
 * per IP and per account.</p>
 */
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final PasswordPolicy passwordPolicy;
    private final RefreshTokenService refreshTokenService;
    private final JwtService jwtService;
    private final OrganizationBootstrap organizationBootstrap;
    private final AuditService auditService;
    private final RateLimiterService rateLimiter;
    private final Clock clock;

    /** Verified against when the account does not exist (timing equalization). */
    private final String unknownAccountHash;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder,
            PasswordPolicy passwordPolicy, RefreshTokenService refreshTokenService, JwtService jwtService,
            OrganizationBootstrap organizationBootstrap, AuditService auditService,
            RateLimiterService rateLimiter, Clock clock) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
        this.refreshTokenService = refreshTokenService;
        this.jwtService = jwtService;
        this.organizationBootstrap = organizationBootstrap;
        this.auditService = auditService;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.unknownAccountHash = passwordEncoder.encode(UlidCreator.getUlid().toString());
    }

    @Transactional
    public AuthSession register(String email, String password, String fullName, String clientIp) {
        rateLimiter.consume("register:ip", clientIp, rateLimiter.registerIpRule());
        passwordPolicy.validate(password);
        String normalizedEmail = normalizeEmail(email);
        if (userRepository.existsByEmail(normalizedEmail)) {
            // Generic message: does not confirm that the address is registered.
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.REGISTRATION_REJECTED,
                    "Registration could not be completed with the provided details.");
        }
        User user = userRepository.save(User.register(
                UlidCreator.getUlid().toString(),
                normalizedEmail,
                passwordEncoder.encode(password),
                fullName.trim(),
                now()));
        OrganizationBootstrap.BootstrapResult organization =
                organizationBootstrap.bootstrapInitialOrganization(user.getId(), user.getFullName());
        auditService.recordInTransaction(AuditActions.USER_REGISTERED, user.getId(), organization.orgId(),
                Map.of("orgPublicId", organization.orgPublicId(), "role", organization.roleName()), clientIp);
        return openSession(user);
    }

    @Transactional
    public AuthSession login(String email, String password, String clientIp) {
        rateLimiter.consume("login:ip", clientIp, rateLimiter.loginIpRule());
        String normalizedEmail = normalizeEmail(email);
        rateLimiter.consume("login:email", normalizedEmail, rateLimiter.loginEmailRule());

        User user = userRepository.findByEmail(normalizedEmail).orElse(null);
        if (user == null) {
            // Constant-cost verification so unknown accounts are not
            // distinguishable from wrong passwords by response time.
            passwordEncoder.matches(password, unknownAccountHash);
            auditService.recordSecurityEvent(AuditActions.LOGIN_FAILURE, null, null,
                    Map.of("reason", "UNKNOWN_ACCOUNT"), clientIp);
            throw invalidCredentials();
        }
        if (!passwordEncoder.matches(password, user.getPasswordHash())) {
            auditService.recordSecurityEvent(AuditActions.LOGIN_FAILURE, user.getId(), null,
                    Map.of("reason", "BAD_PASSWORD"), clientIp);
            throw invalidCredentials();
        }
        if (!user.isActive()) {
            String action = user.getStatus() == UserStatus.SUSPENDED
                    ? AuditActions.ACCOUNT_SUSPENDED : AuditActions.ACCOUNT_DISABLED;
            auditService.recordSecurityEvent(action, user.getId(), null,
                    Map.of("reason", "LOGIN_ATTEMPT_ON_INACTIVE_ACCOUNT"), clientIp);
            throw new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.ACCOUNT_INACTIVE,
                    "This account is not allowed to sign in.");
        }
        user.recordLogin(now());
        auditService.recordInTransaction(AuditActions.LOGIN_SUCCESS, user.getId(), null, Map.of(), clientIp);
        return openSession(user);
    }

    /**
     * Resolves a verified OAuth2 identity to an AIA account (B4) and opens a
     * session.
     *
     * <p>Linking is by normalized email, per the architecture (§18.1, "account
     * linking by verified email"). A new identity self-registers and
     * bootstraps an initial organization — mirroring {@link #register}. An
     * existing account is reused: password accounts get the provider bound for
     * future sign-ins, and SSO-created accounts simply sign in again.</p>
     *
     * <p>Invariants: one (provider, subject) pair owns at most one account —
     * if the provider-side email changed, sign-in is rejected with a generic
     * conflict rather than minting a second account. Inactive accounts are
     * gated exactly like password login. SSO-created accounts have no usable
     * password (an unguessable sentinel hash keeps the password path, its
     * invariants and its timing posture intact).</p>
     */
    @Transactional
    public AuthSession ssoLinkAndOpenSession(String email, String fullName, AuthProvider authProvider,
            String subject, String clientIp) {
        if (authProvider == null || authProvider == AuthProvider.PASSWORD
                || !StringUtils.hasText(email) || !StringUtils.hasText(subject)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.SSO_IDENTITY_INVALID,
                    "The sign-in identity could not be processed.");
        }
        String normalizedEmail = normalizeEmail(email);
        rateLimiter.consume("login:ip", clientIp, rateLimiter.loginIpRule());
        rateLimiter.consume("login:email", normalizedEmail, rateLimiter.loginEmailRule());

        User byEmail = userRepository.findByEmail(normalizedEmail).orElse(null);
        User bySubject = userRepository.findByAuthProviderAndAuthProviderSubject(authProvider, subject).orElse(null);
        if (byEmail == null && bySubject != null) {
            // Same OIDC identity under a different email: refuse to mint a
            // second account; remediation is an admin/out-of-band concern.
            auditService.recordSecurityEvent(AuditActions.SSO_LINK_CONFLICT, bySubject.getId(), null,
                    Map.of("provider", authProvider.name(), "subject", subject), clientIp);
            throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.SSO_IDENTITY_CONFLICT,
                    "SSO sign-in could not be completed.");
        }

        User user;
        if (byEmail == null) {
            user = userRepository.save(User.registeredViaSso(
                    UlidCreator.getUlid().toString(),
                    normalizedEmail,
                    StringUtils.hasText(fullName) ? fullName.trim() : normalizedEmail,
                    authProvider,
                    subject,
                    passwordEncoder.encode(UlidCreator.getUlid().toString()),
                    now()));
            OrganizationBootstrap.BootstrapResult organization =
                    organizationBootstrap.bootstrapInitialOrganization(user.getId(), user.getFullName());
            auditService.recordInTransaction(AuditActions.SSO_REGISTERED, user.getId(), organization.orgId(),
                    Map.of("orgPublicId", organization.orgPublicId(), "role", organization.roleName(),
                            "provider", authProvider.name(), "subject", subject),
                    clientIp);
        } else {
            user = byEmail;
            if (!user.isActive()) {
                String action = user.getStatus() == UserStatus.SUSPENDED
                        ? AuditActions.ACCOUNT_SUSPENDED : AuditActions.ACCOUNT_DISABLED;
                auditService.recordSecurityEvent(action, user.getId(), null,
                        Map.of("reason", "SSO_LOGIN_ATTEMPT_ON_INACTIVE_ACCOUNT"), clientIp);
                throw new ApiException(HttpStatus.FORBIDDEN, ErrorCodes.ACCOUNT_INACTIVE,
                        "This account is not allowed to sign in.");
            }
            if (user.getAuthProviderSubject() != null
                    && !user.getAuthProviderSubject().equals(subject)) {
                // The email is already bound to a different SSO identity.
                auditService.recordSecurityEvent(AuditActions.SSO_LINK_CONFLICT, user.getId(), null,
                        Map.of("provider", authProvider.name(), "subject", subject,
                                "boundProvider", String.valueOf(user.getAuthProvider()),
                                "boundSubject", user.getAuthProviderSubject()),
                        clientIp);
                throw new ApiException(HttpStatus.CONFLICT, ErrorCodes.SSO_IDENTITY_CONFLICT,
                        "SSO sign-in could not be completed.");
            }
            if (user.getAuthProviderSubject() == null) {
                user.bindSsoIdentity(authProvider, subject, now());
                auditService.recordInTransaction(AuditActions.SSO_LINKED, user.getId(), null,
                        Map.of("provider", authProvider.name(), "subject", subject), clientIp);
            }
        }
        user.recordLogin(now());
        auditService.recordInTransaction(AuditActions.SSO_LOGIN_SUCCESS, user.getId(), null,
                Map.of("provider", authProvider.name()), clientIp);
        return openSession(user);
    }

    @Transactional
    public AuthSession refresh(String rawRefreshToken, String clientIp) {
        rateLimiter.consume("refresh:ip", clientIp, rateLimiter.refreshIpRule());
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw invalidRefreshToken();
        }
        RefreshTokenService.Outcome outcome = refreshTokenService.rotate(rawRefreshToken);
        return switch (outcome) {
            case RefreshTokenService.Outcome.Rotated rotated -> {
                User user = userRepository.findById(rotated.userId()).orElse(null);
                if (user == null || !user.isActive()) {
                    // Inactive account: terminate the whole session family.
                    refreshTokenService.revokeFamilyOf(rotated.next().rawToken());
                    throw invalidRefreshToken();
                }
                auditService.recordInTransaction(AuditActions.TOKEN_REFRESH, user.getId(), null,
                        Map.of(), clientIp);
                yield new AuthSession(jwtService.issueAccessToken(user), jwtService.accessTokenTtlSeconds(),
                        rotated.next().rawToken(), user);
            }
            case RefreshTokenService.Outcome.ReuseDetected reuse -> {
                auditService.recordSecurityEvent(AuditActions.TOKEN_REUSE_DETECTED, reuse.userId(), null,
                        Map.of("familyId", reuse.familyId()), clientIp);
                throw invalidRefreshToken();
            }
            case RefreshTokenService.Outcome.Expired expired -> throw invalidRefreshToken();
            case RefreshTokenService.Outcome.Unknown unknown -> throw invalidRefreshToken();
        };
    }

    @Transactional
    public void logout(String rawRefreshToken, AuthenticatedUser user, String clientIp) {
        // Logout is public (cookie-authenticated): only write an audit row when
        // a session family was actually revoked, so anonymous replays of the
        // endpoint cannot flood the audit log.
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        refreshTokenService.revokeFamilyOf(rawRefreshToken).ifPresent(revokedUserId -> {
            Long actor = user != null ? user.id() : revokedUserId;
            auditService.recordInTransaction(AuditActions.LOGOUT, actor, null, Map.of(), clientIp);
        });
    }

    public static String normalizeEmail(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private AuthSession openSession(User user) {
        RefreshTokenService.Issued refresh = refreshTokenService.issue(user.getId());
        return new AuthSession(jwtService.issueAccessToken(user), jwtService.accessTokenTtlSeconds(),
                refresh.rawToken(), user);
    }

    private ApiException invalidCredentials() {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCodes.INVALID_CREDENTIALS,
                "Invalid email or password.");
    }

    private ApiException invalidRefreshToken() {
        return new ApiException(HttpStatus.UNAUTHORIZED, ErrorCodes.INVALID_REFRESH_TOKEN,
                "The session is no longer valid. Please sign in again.");
    }

    private LocalDateTime now() {
        return LocalDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
    }

    /**
     * Result of a successful authentication: what the controller needs to
     * build the response and set the refresh cookie. Never serialized as-is.
     *
     * @param accessToken      signed JWT access token
     * @param expiresInSeconds access-token lifetime
     * @param rawRefreshToken  opaque refresh token (cookie only)
     * @param user             the authenticated user entity
     */
    public record AuthSession(String accessToken, long expiresInSeconds, String rawRefreshToken, User user) {
    }
}
