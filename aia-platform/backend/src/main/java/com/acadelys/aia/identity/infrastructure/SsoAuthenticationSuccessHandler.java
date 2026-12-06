package com.acadelys.aia.identity.infrastructure;

import com.acadelys.aia.common.audit.AuditActions;
import com.acadelys.aia.common.audit.AuditService;
import com.acadelys.aia.common.error.ApiException;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.identity.application.AuthService;
import com.acadelys.aia.identity.domain.AuthProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Map;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2LoginAuthenticationToken;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.DefaultRedirectStrategy;
import org.springframework.security.web.RedirectStrategy;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Completion of the OAuth2 login (B4): resolve the verified identity to an
 * AIA account, open a session and hand it to the SPA.
 *
 * <p>On success the handler (1) links or creates the account by verified
 * email ({@link AuthService#ssoLinkAndOpenSession}), (2) sets the HttpOnly
 * refresh cookie exactly like the classic login endpoints, and (3) redirects
 * the browser to the SPA callback route, where the existing session restore
 * resumes without ever exposing tokens in the redirect URL. Every failure
 * path lands on the same callback with {@code ?sso=error} and an audit row —
 * OAuth2 details never bubble to the client.</p>
 */
@Component
public class SsoAuthenticationSuccessHandler extends SimpleUrlAuthenticationSuccessHandler {

    private final AuthService authService;
    private final RefreshCookieFactory refreshCookieFactory;
    private final AuditService auditService;
    private final SsoProperties properties;

    /**
     * {@code AuthService} is injected lazily: eager resolution would create a
     * wiring cycle — {@code SecurityConfig} (constructor of the customizer
     * list) -> this handler -> {@code AuthService} -> {@code PasswordEncoder},
     * which lives in {@code SecurityConfig}. The handler only needs
     * {@code AuthService} when an OAuth2 login completes, so a proxy is safe.
     */
    public SsoAuthenticationSuccessHandler(@Lazy AuthService authService, RefreshCookieFactory refreshCookieFactory,
            AuditService auditService, SsoProperties properties) {
        this.authService = authService;
        this.refreshCookieFactory = refreshCookieFactory;
        this.auditService = auditService;
        this.properties = properties;
    }

    protected static final RedirectStrategy REDIRECT_STRATEGY = new DefaultRedirectStrategy();

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException {
        String registrationId = registrationIdOf(authentication);
        String clientIp = request.getRemoteAddr();
        try {
            AuthProvider provider = toProvider(registrationId);
            if (provider == null || !(authentication.getPrincipal() instanceof OAuth2User oauth2User)) {
                throw invalidIdentity();
            }
            String email = claim(oauth2User, "email");
            String subject = claim(oauth2User, "sub");
            if (!StringUtils.hasText(email) || !StringUtils.hasText(subject)) {
                throw invalidIdentity();
            }
            String fullName = StringUtils.hasText(claim(oauth2User, "name")) ? claim(oauth2User, "name") : email;

            AuthService.AuthSession session =
                    authService.ssoLinkAndOpenSession(email, fullName, provider, subject, clientIp);
            response.addHeader(HttpHeaders.SET_COOKIE,
                    refreshCookieFactory.create(session.rawRefreshToken()).toString());
            REDIRECT_STRATEGY.sendRedirect(request, response, properties.frontendRedirectUri());
        } catch (IOException exception) {
            throw exception;
        } catch (Exception exception) {
            auditService.recordSecurityEvent(AuditActions.SSO_FAILURE, null, null,
                    Map.of("provider", registrationId == null ? "unknown" : registrationId,
                            "reason", reasonOf(exception)),
                    clientIp);
            REDIRECT_STRATEGY.sendRedirect(request, response, properties.frontendRedirectUri() + "?sso=error");
        }
    }

    private static String registrationIdOf(Authentication authentication) {
        if (authentication instanceof OAuth2LoginAuthenticationToken token) {
            return token.getClientRegistration().getRegistrationId();
        }
        return null;
    }

    private static AuthProvider toProvider(String registrationId) {
        return switch (registrationId) {
            case "google" -> AuthProvider.GOOGLE;
            case "microsoft" -> AuthProvider.MICROSOFT;
            case null, default -> null;
        };
    }

    private static String claim(OAuth2User oauth2User, String name) {
        Object value = oauth2User.getAttributes().get(name);
        return value == null ? null : String.valueOf(value);
    }

    private static ApiException invalidIdentity() {
        return new ApiException(HttpStatus.BAD_REQUEST, ErrorCodes.SSO_IDENTITY_INVALID,
                "The sign-in identity could not be processed.");
    }

    private static String reasonOf(Exception exception) {
        if (exception instanceof ApiException apiException) {
            return apiException.getCode();
        }
        return exception.getClass().getSimpleName();
    }
}
