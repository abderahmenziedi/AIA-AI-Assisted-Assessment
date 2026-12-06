package com.acadelys.aia.common.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.Set;

/**
 * Central access point for the trusted request context. Future modules obtain
 * CurrentUser / CurrentOrganization / CurrentPermissions from here instead of
 * re-reading headers or the security context directly.
 */
@Component
public class CurrentContext {

    /** The authenticated user, or empty for anonymous requests. */
    public Optional<AuthenticatedUser> user() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AuthenticatedUser user) {
            return Optional.of(user);
        }
        return Optional.empty();
    }

    /** The authenticated user; fails with 401 semantics if absent. */
    public AuthenticatedUser requireUser() {
        return user().orElseThrow(() ->
                new AuthenticationCredentialsNotFoundException("No authenticated user in request context."));
    }

    /** The active organization context, if the request addressed one. */
    public Optional<OrgContext> organization() {
        return TenantContextHolder.current();
    }

    /** The active organization context; fails with 403 semantics if absent. */
    public OrgContext requireOrganization() {
        return organization().orElseThrow(() ->
                new AccessDeniedException("No active organization context for this request."));
    }

    /** Effective permissions in the active organization (empty when none). */
    public Set<Permission> permissions() {
        return organization().map(OrgContext::permissions).orElse(Set.of());
    }
}
