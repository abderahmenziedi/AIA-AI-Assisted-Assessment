package com.acadelys.aia.identity.domain;

/**
 * Lifecycle of one refresh-token row inside a rotation family.
 */
public enum RefreshTokenStatus {

    /** Current usable token of the family. */
    ACTIVE,

    /** Superseded by rotation; presenting it again signals theft. */
    ROTATED,

    /** Explicitly revoked (logout or family invalidation). */
    REVOKED
}
