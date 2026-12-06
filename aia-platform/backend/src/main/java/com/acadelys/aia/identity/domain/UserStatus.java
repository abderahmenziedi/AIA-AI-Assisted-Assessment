package com.acadelys.aia.identity.domain;

/**
 * Account lifecycle states (smallest sensible model, prompt/architecture §8).
 */
public enum UserStatus {

    /** Normal account: may authenticate. */
    ACTIVE,

    /** Temporarily blocked by an administrator: authentication rejected. */
    SUSPENDED,

    /** Permanently deactivated: authentication rejected. */
    DISABLED
}
