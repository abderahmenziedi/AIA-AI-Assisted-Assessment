package com.acadelys.aia.common.security;

import java.util.Set;

/**
 * Trusted per-request organization (tenant) context.
 *
 * <p>Built exclusively by {@link OrganizationContextFilter} after validating
 * that the authenticated user holds an ACTIVE membership in the organization
 * addressed by the URL path. Client-supplied organization identifiers are
 * never trusted directly.</p>
 *
 * @param orgId       internal organization identifier used for tenant scoping
 * @param orgPublicId public ULID of the organization
 * @param orgName     display name of the organization
 * @param roleName    the member's role inside this organization
 * @param permissions effective permission set granted by the role
 */
public record OrgContext(
        Long orgId,
        String orgPublicId,
        String orgName,
        String roleName,
        Set<Permission> permissions) {

    public OrgContext {
        permissions = Set.copyOf(permissions);
    }

    public boolean hasPermission(Permission permission) {
        return permissions.contains(permission);
    }
}
