package com.acadelys.aia.candidate.application;

import java.time.LocalDateTime;

/**
 * Delivery abstraction for invitations (hexagonal port). The domain emits
 * "this invitation must reach the candidate"; how it travels (email
 * provider, dev log, …) is an adapter concern added in a later phase —
 * no provider is hardwired here.
 */
public interface InvitationNotificationPort {

    /** Dispatches one invitation to its candidate. */
    void deliver(InvitationDelivery delivery);

    /**
     * Everything an adapter may need to compose the message. The
     * {@code invitationUrl} contains the raw token: adapters MUST NOT write
     * it to production logs (see the logging adapter's dev-profile guard).
     *
     * @param candidateEmail    recipient address
     * @param candidateName     recipient display name
     * @param jobTitle          role title
     * @param organizationName  inviting organization
     * @param invitationUrl     candidate entry URL (carries the raw token)
     * @param expiresAt         invitation deadline
     * @param invitationPublicId invitation reference for correlation/logs
     */
    record InvitationDelivery(
            String candidateEmail,
            String candidateName,
            String jobTitle,
            String organizationName,
            String invitationUrl,
            LocalDateTime expiresAt,
            String invitationPublicId) {
    }
}
