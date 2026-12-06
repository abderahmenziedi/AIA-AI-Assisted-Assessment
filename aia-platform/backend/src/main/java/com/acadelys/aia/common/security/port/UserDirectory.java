package com.acadelys.aia.common.security.port;

import java.util.Collection;
import java.util.Map;

/**
 * Port: safe read-only user lookups for other modules (e.g. the organization
 * module rendering member lists). Implemented by the identity module. Never
 * exposes credentials or security material.
 */
public interface UserDirectory {

    /** Safe projections of the requested users, keyed by internal id. */
    Map<Long, UserView> usersByIds(Collection<Long> userIds);

    /**
     * Safe projection of a user.
     *
     * @param id       internal id (for correlation only, not for API exposure)
     * @param publicId public ULID
     * @param email    normalized email
     * @param fullName display name
     * @param status   account status name (e.g. ACTIVE)
     */
    record UserView(Long id, String publicId, String email, String fullName, String status) {
    }
}
