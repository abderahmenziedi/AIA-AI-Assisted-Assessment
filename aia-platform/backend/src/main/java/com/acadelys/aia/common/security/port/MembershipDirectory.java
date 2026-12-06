package com.acadelys.aia.common.security.port;

import com.acadelys.aia.common.security.OrgContext;

import java.util.List;
import java.util.Optional;

/**
 * Port: resolves organization memberships for a user. Implemented by the
 * organization module; consumed by the organization-context filter and by
 * the identity module ({@code GET /me}) without a direct module dependency.
 */
public interface MembershipDirectory {

    /**
     * Resolves the tenant context for a user addressing an organization.
     *
     * @return the context if the user holds an ACTIVE membership in an
     *     ACTIVE organization with the given public id; empty otherwise
     *     (including when the organization does not exist — callers must not
     *     distinguish the two cases in responses)
     */
    Optional<OrgContext> resolveContext(Long userId, String orgPublicId);

    /**
     * Resolves the tenant context by internal organization id, for channels
     * that reference the organization only through a domain object (e.g.
     * live-interview WebSocket rooms) rather than an org-scoped URL.
     *
     * @return the context if the user holds an ACTIVE membership in an
     *     ACTIVE organization with the given id; empty otherwise...
     */
    Optional<OrgContext> resolveContextByOrgId(Long userId, Long orgId);

    /** All ACTIVE memberships of a user, for safe user-facing summaries. */
    List<MembershipView> membershipsOf(Long userId);

    /**
     * Safe projection of one membership.
     *
     * @param orgPublicId public ULID of the organization
     * @param orgName     organization display name
     * @param roleName    role held by the user in this organization
     */
    record MembershipView(String orgPublicId, String orgName, String roleName) {
    }
}
