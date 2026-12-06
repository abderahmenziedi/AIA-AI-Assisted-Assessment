package com.acadelys.aia.notification;

import com.acadelys.aia.candidate.application.InvitationNotificationPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Development delivery adapter: records that an invitation was dispatched.
 *
 * <p>Token safety: the invitation URL (which embeds the raw token) is
 * logged ONLY when {@code aia.invitations.log-links=true} — set exclusively
 * in the local profile. With the default ({@code false}, used by prod and
 * test) the log line carries the invitation reference and a masked
 * recipient, never the link. A real email adapter replaces this in a later
 * phase behind the same port.</p>
 */
@Component
public class InvitationLogNotifier implements InvitationNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(InvitationLogNotifier.class);

    private final boolean logLinks;

    public InvitationLogNotifier(@Value("${aia.invitations.log-links:false}") boolean logLinks) {
        this.logLinks = logLinks;
    }

    @Override
    public void deliver(InvitationDelivery delivery) {
        if (logLinks) {
            log.info("Invitation {} for {} ({}) expires {} — link: {}",
                    delivery.invitationPublicId(), maskEmail(delivery.candidateEmail()),
                    delivery.jobTitle(), delivery.expiresAt(), delivery.invitationUrl());
        } else {
            log.info("Invitation {} dispatched to {} for '{}' (expires {}).",
                    delivery.invitationPublicId(), maskEmail(delivery.candidateEmail()),
                    delivery.jobTitle(), delivery.expiresAt());
        }
    }

    /** j***@example.com — enough for correlation, useless for harvesting. */
    static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***" + (at >= 0 ? email.substring(at) : "");
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
