package com.acadelys.aia.common.security;

import com.acadelys.aia.common.error.ApiErrorResponse;
import com.acadelys.aia.common.error.ErrorCodes;
import com.acadelys.aia.common.security.port.MembershipDirectory;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Establishes the trusted tenant context for organization-scoped routes
 * ({@code /api/v1/orgs/{orgPublicId}/**}, architecture doc §10.3).
 *
 * <p>The organization identifier in the URL is treated as a claim, not a
 * fact: it is validated against the authenticated user's ACTIVE memberships.
 * On success the {@link OrgContext} is stored in {@link TenantContextHolder}
 * and the security context is enriched with the member's permissions as
 * authorities, enabling {@code @PreAuthorize("hasAuthority('…')")} method
 * security. On failure the request is rejected with 403 — identically for
 * "organization does not exist" and "not a member", so organization ids
 * cannot be enumerated.</p>
 */
@Component
public class OrganizationContextFilter extends OncePerRequestFilter {

    /** Matches /api/v1/orgs/{ULID}/… (Crockford base32, 26 chars). */
    private static final Pattern ORG_PATH = Pattern.compile("^/api/v1/orgs/([0-9A-HJKMNP-TV-Z]{26})(?:/.*)?$");

    private final MembershipDirectory membershipDirectory;
    private final ObjectMapper objectMapper;

    public OrganizationContextFilter(MembershipDirectory membershipDirectory, ObjectMapper objectMapper) {
        this.membershipDirectory = membershipDirectory;
        this.objectMapper = objectMapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Matcher matcher = ORG_PATH.matcher(request.getRequestURI());
        if (!matcher.matches()) {
            chain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof AuthenticatedUser user)) {
            // Unauthenticated: let the authorization rules answer with 401.
            chain.doFilter(request, response);
            return;
        }
        Optional<OrgContext> context = membershipDirectory.resolveContext(user.id(), matcher.group(1));
        if (context.isEmpty()) {
            writeForbidden(response);
            return;
        }
        try {
            TenantContextHolder.set(context.get());
            List<SimpleGrantedAuthority> authorities = context.get().permissions().stream()
                    .map(permission -> new SimpleGrantedAuthority(permission.name()))
                    .toList();
            SecurityContextHolder.getContext()
                    .setAuthentication(new UsernamePasswordAuthenticationToken(user, null, authorities));
            chain.doFilter(request, response);
        } finally {
            TenantContextHolder.clear();
        }
    }

    private void writeForbidden(HttpServletResponse response) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        objectMapper.writeValue(response.getOutputStream(),
                ApiErrorResponse.of(ErrorCodes.ACCESS_DENIED, "You do not have access to this organization."));
    }
}
