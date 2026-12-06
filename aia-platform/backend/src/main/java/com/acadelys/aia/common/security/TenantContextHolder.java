package com.acadelys.aia.common.security;

import java.util.Optional;

/**
 * Request-scoped holder of the active {@link OrgContext} (tenant).
 *
 * <p>Set only by {@link OrganizationContextFilter} after membership
 * validation (REST) or by the live-interview WebSocket tenant interceptor
 * (STOMP), cleared in a {@code finally} block at the end of the request/
 * message. Application services and repositories obtain the tenant boundary
 * from here instead of trusting identifiers in request bodies or headers —
 * this is the structural half of the multi-tenancy strategy (architecture
 * doc §10.3).</p>
 */
public final class TenantContextHolder {

    private static final ThreadLocal<OrgContext> CONTEXT = new ThreadLocal<>();

    private TenantContextHolder() {
    }

    public static void set(OrgContext context) {
        CONTEXT.set(context);
    }

    public static void clear() {
        CONTEXT.remove();
    }

    public static Optional<OrgContext> current() {
        return Optional.ofNullable(CONTEXT.get());
    }
}
