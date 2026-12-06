package com.acadelys.aia.notification;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * SMTP mail layer configuration (B3), bound from {@code aia.mail.*}.
 * Disabled by default — invitations then fall back to the log-only
 * delivery adapter. The {@code from} address and a real SMTP endpoint are
 * required as soon as mail is enabled.
 *
 * @param enabled  master switch (default false)
 * @param from     envelope address the recipient sees in From
 * @param host     SMTP server host
 * @param port     SMTP server port
 * @param username SMTP login (blank for anonymous relays)
 * @param password SMTP login password
 * @param auth     use SMTP AUTH
 * @param starttls upgrade the connection with STARTTLS
 */
@ConfigurationProperties(prefix = "aia.mail")
public record MailProperties(
        boolean enabled,
        String from,
        String host,
        int port,
        String username,
        String password,
        boolean auth,
        boolean starttls) {

    /** Whether a real SMTP endpoint + from-address are configured. */
    public boolean deliverable() {
        return enabled && from != null && !from.isBlank()
                && host != null && !host.isBlank();
    }
}