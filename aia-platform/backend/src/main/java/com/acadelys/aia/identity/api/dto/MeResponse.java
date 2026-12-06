package com.acadelys.aia.identity.api.dto;

import java.util.List;

/**
 * Response of {@code GET /api/v1/me}.
 *
 * @param id            public ULID of the user
 * @param email         normalized email
 * @param fullName      display name
 * @param status        account status
 * @param organizations ACTIVE organization memberships
 */
public record MeResponse(
        String id,
        String email,
        String fullName,
        String status,
        List<OrganizationSummary> organizations) {

    public MeResponse {
        organizations = List.copyOf(organizations);
    }

    /**
     * One membership entry.
     *
     * @param id   public ULID of the organization
     * @param name organization display name
     * @param role role held by the current user
     */
    public record OrganizationSummary(String id, String name, String role) {
    }
}
