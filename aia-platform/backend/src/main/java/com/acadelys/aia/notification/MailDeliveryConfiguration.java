package com.acadelys.aia.notification;

import java.util.Properties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * Builds the {@link JavaMailSender} used by {@link SmtpInvitationNotifier}
 * from {@code aia.mail.*} properties. Only created when the layer is
 * enabled — and only when it can actually deliver
 * ({@link MailProperties#deliverable()}, so a missing SMTP endpoint fails
 * fast at startup instead of at send time).
 *
 * <p>The app deliberately does not rely on Boot's mail auto-configuration:
 * connection behavior is fully deterministic across environments.</p>
 */
@Configuration
@ConditionalOnProperty(prefix = "aia.mail", name = "enabled", havingValue = "true")
public class MailDeliveryConfiguration {

    @Bean
    JavaMailSender javaMailSender(MailProperties mailProperties) {
        if (!mailProperties.deliverable()) {
            throw new IllegalStateException(
                    "Email layer is enabled (aia.mail.enabled=true) but no SMTP endpoint or "
                            + "from-address is configured. Set SMTP_HOST/SMTP_PORT and MAIL_FROM, "
                            + "or set MAIL_ENABLED=false to keep log-only delivery.");
        }
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(mailProperties.host());
        sender.setPort(mailProperties.port());
        sender.setUsername(mailProperties.username());
        sender.setPassword(mailProperties.password());
        Properties javaMailProps = sender.getJavaMailProperties();
        javaMailProps.put("mail.smtp.auth", String.valueOf(mailProperties.auth()));
        javaMailProps.put("mail.smtp.starttls.enable", String.valueOf(mailProperties.starttls()));
        javaMailProps.put("mail.smtp.connectiontimeout", "5000");
        javaMailProps.put("mail.smtp.timeout", "5000");
        javaMailProps.put("mail.transport.protocol", "smtp");
        return sender;
    }
}