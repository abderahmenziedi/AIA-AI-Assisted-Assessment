package com.acadelys.aia.notification;

import com.acadelys.aia.candidate.application.InvitationNotificationPort;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Primary;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

/**
 * Real email delivery adapter (B3) behind {@code InvitationNotificationPort}.
 *
 * <p>Active only when {@code aia.mail.enabled=true} (SMTP configured via
 * {@code spring.mail.*}, see application.yml). While active it is the
 * {@code @Primary} implementation; the log adapter still exists purely as
 * the disabled fallback and is not injected.</p>
 *
 * <p>Delivery failures are logged (masked recipient, never the token link)
 * and swallowed: issuing an invitation or the reminder sweep must not
 * break the surrounding business transaction because an upstream mail
 * server hiccuped.</p>
 */
@Component
@Primary
@ConditionalOnProperty(prefix = "aia.mail", name = "enabled", havingValue = "true")
public class SmtpInvitationNotifier implements InvitationNotificationPort {

    private static final Logger log = LoggerFactory.getLogger(SmtpInvitationNotifier.class);

    /** Expiry timestamps are stored in UTC (DB convention V2–V5). */
    private static final DateTimeFormatter EXPIRY_FORMAT =
            DateTimeFormatter.ofPattern("d MMM yyyy 'at' HH:mm 'UTC'");

    private final JavaMailSender mailSender;
    private final MailProperties mailProperties;

    public SmtpInvitationNotifier(JavaMailSender mailSender, MailProperties mailProperties) {
        this.mailSender = mailSender;
        this.mailProperties = mailProperties;
    }

    @Override
    public void deliver(InvitationDelivery delivery) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(mailProperties.from());
            helper.setTo(delivery.candidateEmail());
            helper.setSubject(subject(delivery));
            helper.setText(plainText(delivery), htmlText(delivery));
            mailSender.send(message);
            log.info("Invitation {} mailed to {} for '{}' (expires {}).",
                    delivery.invitationPublicId(), maskEmail(delivery.candidateEmail()),
                    delivery.jobTitle(), delivery.expiresAt());
        } catch (MessagingException | MailException exception) {
            log.error("Failed to mail invitation {} to {}: {}",
                    delivery.invitationPublicId(), maskEmail(delivery.candidateEmail()),
                    exception.getMessage());
        }
    }

    private static String subject(InvitationDelivery delivery) {
        String role = delivery.jobTitle();
        if (delivery.organizationName() == null || delivery.organizationName().isBlank()) {
            return "You're invited to an interview: " + role;
        }
        return "You're invited to an interview: " + role + " at " + delivery.organizationName();
    }

    private static String organizationClause(InvitationDelivery delivery) {
        if (delivery.organizationName() == null || delivery.organizationName().isBlank()) {
            return "";
        }
        return " at " + HtmlUtils.htmlEscape(delivery.organizationName());
    }

    private static String plainText(InvitationDelivery delivery) {
        return "Hello " + delivery.candidateName() + ",\n\n"
                + "You have been invited to complete the assessment step for the role of "
                + delivery.jobTitle() + organizationClause(delivery) + ".\n\n"
                + "Open the link below to accept the invitation and start:\n"
                + delivery.invitationUrl() + "\n\n"
                + "This invitation expires on "
                + EXPIRY_FORMAT.format(delivery.expiresAt()) + ".\n"
                + "The link is personal — please do not share it.\n";
    }

    private static String htmlText(InvitationDelivery delivery) {
        return "<!doctype html>"
                + "<html><head><meta charset=\"utf-8\"></head>"
                + "<body style=\"font-family:Arial,Helvetica,sans-serif;color:#1f2937;margin:0;padding:0;\">"
                + "<table role=\"presentation\" width=\"100%\" cellspacing=\"0\" cellpadding=\"0\">"
                + "<tr><td align=\"center\" style=\"padding:32px 16px;\">"
                + "<table role=\"presentation\" width=\"560\" cellspacing=\"0\" cellpadding=\"0\" "
                + "style=\"max-width:560px;width:100%;background:#ffffff;border:1px solid #e5e7eb;"
                + "border-radius:12px;padding:32px;\">"
                + "<tr><td style=\"font-size:18px;font-weight:bold;padding-bottom:16px;\">"
                + "You're invited to an interview</td></tr>"
                + "<tr><td style=\"font-size:14px;line-height:1.6;padding-bottom:20px;\">"
                + "Hello <b>" + HtmlUtils.htmlEscape(delivery.candidateName()) + "</b>,<br><br>"
                + "You have been invited to complete the assessment step for the role of <b>"
                + HtmlUtils.htmlEscape(delivery.jobTitle()) + "</b>"
                + organizationClause(delivery) + ".</td></tr>"
                + "<tr><td style=\"padding-bottom:20px;\">"
                + "<a href=\"" + delivery.invitationUrl() + "\" "
                + "style=\"display:inline-block;background:#2563eb;color:#ffffff;text-decoration:none;"
                + "font-size:14px;font-weight:bold;padding:12px 24px;border-radius:8px;\">"
                + "Accept &amp; start your assessment</a></td></tr>"
                + "<tr><td style=\"font-size:12px;color:#6b7280;line-height:1.6;\">"
                + "This invitation expires on <b>"
                + EXPIRY_FORMAT.format(delivery.expiresAt()) + "</b>.<br>"
                + "The link is personal — please do not share it.</td></tr>"
                + "</table></td></tr></table></body></html>";
    }

    private static String maskEmail(String email) {
        return InvitationLogNotifier.maskEmail(email);
    }
}