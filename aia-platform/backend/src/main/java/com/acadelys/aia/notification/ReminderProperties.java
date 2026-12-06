package com.acadelys.aia.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Invitation relance (reminder) policy (B3), bound from
 * {@code aia.invitations.reminder.*}. The sweep replaces an unopened
 * invitation with a fresh single-use token (resend policy A) once the
 * initial outreach is older than {@code firstAfterHours}, then again every
 * {@code intervalHours} until {@code max} relances have been sent. It is a
 * no-op unless mail delivery is enabled too.
 *
 * @param enabled         master switch
 * @param max             reminder budget per invitation
 * @param firstAfterHours age of the first outreach that triggers relance 1
 * @param intervalHours   spacing between consecutive relances
 */
@ConfigurationProperties(prefix = "aia.invitations.reminder")
public record ReminderProperties(boolean enabled, int max, int firstAfterHours, int intervalHours) {
}