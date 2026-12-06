package com.acadelys.aia.common.security.port;

/**
 * Port: creates the initial organization for a newly registered user
 * (architecture doc §8: registration bootstraps a personal workspace with an
 * OWNER membership). Implemented by the organization module; consumed by the
 * identity module's registration flow.
 */
public interface OrganizationBootstrap {

    /**
     * Creates an ACTIVE organization plus an ACTIVE OWNER membership for the
     * user, inside the caller's transaction.
     *
     * @param userId   internal id of the freshly created user
     * @param fullName used to derive the workspace name
     * @return safe projection of the created organization
     */
    BootstrapResult bootstrapInitialOrganization(Long userId, String fullName);

    /**
     * Result of the bootstrap.
     *
     * @param orgId       internal organization id (for audit records)
     * @param orgPublicId public ULID
     * @param orgName     generated workspace name
     * @param roleName    role granted to the user (OWNER)
     */
    record BootstrapResult(Long orgId, String orgPublicId, String orgName, String roleName) {
    }
}
